package pl.petowner;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.mojang.authlib.GameProfile;
import net.minecraft.client.Minecraft;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;

final class ProfileNetwork {
    private static final Pattern NAME = Pattern.compile("[a-zA-Z0-9_]{1,16}");
    private static final Pattern TEXTURE = Pattern.compile("/texture/[a-f0-9]{32,64}");
    private static final long REQUEST_INTERVAL = 2500;
    private static final long NOT_FOUND_TTL = Duration.ofHours(12).toMillis();
    private static final int MAX_SKIN_BYTES = 512 * 1024;
    private static final int MAX_QUEUE = 64;

    private final PetOwnerClient mod;
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5))
            .followRedirects(HttpClient.Redirect.NEVER).build();
    private final ExecutorService skinDisk = Executors.newSingleThreadExecutor(Thread.ofPlatform()
            .name("PetOwner skin cache").daemon().factory());
    private final LinkedHashMap<UUID, String> queued = new LinkedHashMap<>();
    private final Map<UUID, Long> retryAfterFailure = new LinkedHashMap<>();
    private final Map<String, CompletableFuture<byte[]>> skinWork = new LinkedHashMap<>();
    private final Map<String, Long> skinFailures = new LinkedHashMap<>();
    private UUID running;
    private long nextRequest;
    private int failures;
    private boolean closed;

    ProfileNetwork(PetOwnerClient mod) {
        this.mod = mod;
        long now = System.currentTimeMillis();
        if (mod.database.missingUntil.values().removeIf(until -> until <= now)) {
            mod.database.changed();
        }
    }

    static boolean validName(String name) {
        return NAME.matcher(name).matches();
    }

    void need(UUID uuid, String server) {
        if (closed || !mod.settings.enabled(Settings.Option.LOOKUP) || uuid.version() == 3
                || uuid.equals(running) || mod.database.name(uuid) != null || queued.size() >= MAX_QUEUE) {
            return;
        }
        long now = System.currentTimeMillis();
        if (mod.database.missingUntil.getOrDefault(uuid, 0L) > now
                || retryAfterFailure.getOrDefault(uuid, 0L) > now) {
            return;
        }
        if (mod.database.missingUntil.remove(uuid) != null) {
            mod.database.changed();
        }
        queued.putIfAbsent(uuid, server);
    }

    void tick(long now) {
        if (!mod.settings.enabled(Settings.Option.LOOKUP)) {
            queued.clear();
            return;
        }
        if (running != null || queued.isEmpty() || now < nextRequest || now < mod.database.lookupPausedUntil) {
            return;
        }
        var entry = queued.pollFirstEntry();
        UUID uuid = entry.getKey();
        if (mod.database.name(uuid) != null) {
            return;
        }
        running = uuid;
        nextRequest = now + REQUEST_INTERVAL;
        URI uri = URI.create("https://sessionserver.mojang.com/session/minecraft/profile/"
                + uuid.toString().replace("-", ""));
        get(uri).whenComplete((response, error) -> Minecraft.getInstance().execute(
                () -> finish(uuid, entry.getValue(), response, error)));
    }

    private void finish(UUID uuid, String server, HttpResponse<byte[]> response, Throwable error) {
        running = null;
        if (closed || !mod.settings.enabled(Settings.Option.LOOKUP)) {
            return;
        }
        long now = System.currentTimeMillis();
        if (error == null && response.statusCode() == 429) {
            failures = Math.min(failures + 1, 5);
            long fallback = now + Duration.ofMinutes(1L << (failures - 1)).toMillis();
            long header = response.headers().firstValue("Retry-After")
                    .map(value -> retryAt(value, now)).orElse(0L);
            mod.database.lookupPausedUntil = Math.max(header, fallback);
            mod.database.changed();
            mod.saveDatabase();
            return;
        }
        if (mod.database.name(uuid) != null) {
            return;
        }
        if (error == null) {
            if (response.statusCode() == 204 || response.statusCode() == 404) {
                mod.database.missingUntil.put(uuid, now + NOT_FOUND_TTL);
                mod.database.changed();
                failures = 0;
                return;
            }
            if (response.statusCode() == 200 && importProfile(uuid, server, response.body(), now)) {
                failures = 0;
                return;
            }
        }
        failures = Math.min(failures + 1, 5);
        nextRequest = now + Duration.ofSeconds(5L << (failures - 1)).toMillis();
        retryAfterFailure.entrySet().removeIf(entry -> entry.getValue() <= now);
        retryAfterFailure.put(uuid, now + Duration.ofMinutes(2).toMillis());
    }

    private boolean importProfile(UUID uuid, String server, byte[] body, long now) {
        if (body.length > 32_768) {
            return false;
        }
        try {
            JsonObject json = JsonParser.parseString(new String(body, StandardCharsets.UTF_8)).getAsJsonObject();
            String id = json.get("id").getAsString();
            String name = json.get("name").getAsString();
            if (!id.equalsIgnoreCase(uuid.toString().replace("-", "")) || !validName(name)) {
                return false;
            }
            String skin = null;
            if (json.has("properties") && json.get("properties").isJsonArray()) {
                for (var element : json.getAsJsonArray("properties")) {
                    JsonObject property = element.getAsJsonObject();
                    if ("textures".equals(property.get("name").getAsString())) {
                        skin = decodeSkin(property.get("value").getAsString());
                        break;
                    }
                }
            }
            mod.database.observeProfile(uuid, name, skin, null, now, false);
            mod.database.bindWatches(uuid, name, server);
            return true;
        } catch (RuntimeException invalid) {
            return false;
        }
    }

    private static long retryAt(String header, long now) {
        try {
            long seconds = Long.parseLong(header);
            return now + Duration.ofSeconds(Math.clamp(seconds, 0, 7 * 86400)).toMillis();
        } catch (NumberFormatException notSeconds) {
            try {
                return ZonedDateTime.parse(header, DateTimeFormatter.RFC_1123_DATE_TIME).toInstant().toEpochMilli();
            } catch (RuntimeException invalid) {
                return 0;
            }
        }
    }

    static String skinFrom(GameProfile profile) {
        for (var textures : profile.properties().get("textures")) {
            String skin = decodeSkin(textures.value());
            if (skin != null) {
                return skin;
            }
        }
        return null;
    }

    private static String decodeSkin(String property) {
        if (property.length() > 8192) {
            return null;
        }
        try {
            String text = new String(Base64.getDecoder().decode(property), StandardCharsets.UTF_8);
            JsonObject json = JsonParser.parseString(text).getAsJsonObject();
            String url = json.getAsJsonObject("textures").getAsJsonObject("SKIN").get("url").getAsString();
            String hash = textureHash(url);
            return hash == null ? null : "https://textures.minecraft.net/texture/" + hash;
        } catch (RuntimeException invalid) {
            return null;
        }
    }

    private static String textureHash(String url) {
        try {
            URI uri = URI.create(url);
            if ("textures.minecraft.net".equalsIgnoreCase(uri.getHost()) && uri.getPort() == -1
                    && uri.getQuery() == null && uri.getFragment() == null && uri.getUserInfo() == null
                    && ("http".equals(uri.getScheme()) || "https".equals(uri.getScheme()))
                    && TEXTURE.matcher(uri.getRawPath()).matches()) {
                return uri.getRawPath().substring("/texture/".length());
            }
        } catch (IllegalArgumentException ignored) {
        }
        return null;
    }

    CompletableFuture<byte[]> skin(String url) {
        String hash = textureHash(url);
        if (hash == null || closed || !mod.settings.enabled(Settings.Option.SKINS)) {
            return CompletableFuture.completedFuture(null);
        }
        CompletableFuture<byte[]> pending = skinWork.get(hash);
        if (pending != null) {
            return pending;
        }
        long now = System.currentTimeMillis();
        if (skinWork.size() >= 4 || skinFailures.getOrDefault(hash, 0L) > now) {
            return CompletableFuture.completedFuture(null);
        }
        Path path = mod.files.directory.resolve("skins").resolve(hash + ".png");
        CompletableFuture<byte[]> work = CompletableFuture
                .supplyAsync(() -> cachedSkin(path), skinDisk)
                .thenCompose(cached -> cached != null ? CompletableFuture.completedFuture(cached)
                        : get(URI.create("https://textures.minecraft.net/texture/" + hash))
                                .thenApplyAsync(response -> saveSkin(path, response), skinDisk))
                .exceptionally(error -> null);
        skinWork.put(hash, work);
        work.whenComplete((data, error) -> Minecraft.getInstance().execute(() -> {
            skinWork.remove(hash);
            if (data == null) {
                long finished = System.currentTimeMillis();
                skinFailures.entrySet().removeIf(entry -> entry.getValue() <= finished);
                skinFailures.put(hash, finished + Duration.ofMinutes(2).toMillis());
            }
        }));
        return work;
    }

    private static byte[] cachedSkin(Path path) {
        try {
            if (Files.size(path) <= MAX_SKIN_BYTES) {
                byte[] data = Files.readAllBytes(path);
                return validPng(data) ? data : null;
            }
        } catch (IOException ignored) {
        }
        return null;
    }

    private static byte[] saveSkin(Path path, HttpResponse<byte[]> response) {
        byte[] data = response.body();
        if (response.statusCode() != 200 || !validPng(data)) {
            return null;
        }
        try {
            LocalFiles.write(path, data);
        } catch (IOException ignored) {
        }
        return data;
    }

    private static boolean validPng(byte[] data) {
        if (data.length < 24 || data.length > MAX_SKIN_BYTES) {
            return false;
        }
        ByteBuffer bytes = ByteBuffer.wrap(data);
        if (bytes.getLong() != 0x89504E470D0A1A0AL || bytes.getInt() != 13 || bytes.getInt() != 0x49484452) {
            return false;
        }
        int width = bytes.getInt();
        int height = bytes.getInt();
        return width >= 64 && width <= 1024 && width % 64 == 0 && (height == width || height * 2L == width);
    }

    private CompletableFuture<HttpResponse<byte[]>> get(URI uri) {
        HttpRequest request = HttpRequest.newBuilder(uri).timeout(Duration.ofSeconds(8))
                .header("User-Agent", "PetOwner-Fabric/1.0").GET().build();
        return http.sendAsync(request, HttpResponse.BodyHandlers.ofByteArray()).orTimeout(10, TimeUnit.SECONDS);
    }

    int pending() {
        return queued.size() + (running == null ? 0 : 1);
    }

    void disconnected(String server) {
        queued.values().removeIf(server::equals);
    }

    void close() {
        closed = true;
        queued.clear();
        http.shutdownNow();
        skinDisk.shutdown();
    }
}
