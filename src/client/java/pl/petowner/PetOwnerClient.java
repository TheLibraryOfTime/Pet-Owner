package pl.petowner;

import com.mojang.authlib.GameProfile;
import com.mojang.brigadier.suggestion.Suggestions;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientLifecycleEvents;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.message.v1.ClientSendMessageEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.fabric.api.client.rendering.v1.hud.HudElementRegistry;
import net.fabricmc.fabric.api.client.rendering.v1.hud.VanillaHudElements;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.client.multiplayer.ServerData;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.resources.Identifier;
import net.minecraft.world.level.storage.LevelResource;

import java.net.InetSocketAddress;
import java.net.SocketAddress;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.function.Supplier;

public final class PetOwnerClient implements ClientModInitializer {
    private static final String SETTINGS_FILE = "settings.json";
    private static final String DATABASE_FILE = "database.json";
    private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("dd.MM.yyyy HH:mm")
            .withZone(ZoneId.systemDefault());
    private static final long TAB_HEARTBEAT = Duration.ofMinutes(1).toMillis();
    private static PetOwnerClient instance;

    final Minecraft client = Minecraft.getInstance();
    private final Map<UUID, TabVisit> tab = new HashMap<>();
    LocalFiles files;
    Settings settings;
    PetDatabase database;
    ProfileNetwork network;
    PetTracker tracker;
    PetCommands commands;
    FinderHud finderHud;
    private String server;
    private Supplier<Screen> pendingScreen;
    private int ticks;

    private record TabVisit(GameProfile profile, String skin, long writtenAt) { }

    @Override
    public void onInitializeClient() {
        instance = this;
        files = new LocalFiles(FabricLoader.getInstance().getConfigDir().resolve("petowner"));
        settings = files.load(SETTINGS_FILE, Settings.class, Settings::new);
        settings.validateLoadedValues();
        if (Files.notExists(files.directory.resolve(SETTINGS_FILE))) {
            files.save(SETTINGS_FILE, settings.snapshot());
        }
        database = files.load(DATABASE_FILE, PetDatabase.class, PetDatabase::new);
        database.normalize();
        network = new ProfileNetwork(this);
        finderHud = new FinderHud(this);
        tracker = new PetTracker(this);
        commands = new PetCommands(this);
        HudElementRegistry.attachElementBefore(VanillaHudElements.CHAT,
                Identifier.fromNamespaceAndPath("petowner", "finder"), finderHud::render);

        ClientPlayConnectionEvents.JOIN.register((connection, sender, minecraft) -> joined(connection));
        ClientPlayConnectionEvents.DISCONNECT.register((connection, minecraft) -> disconnected());
        ClientTickEvents.END_CLIENT_TICK.register(minecraft -> tick());
        ClientLifecycleEvents.CLIENT_STOPPING.register(minecraft -> {
            endTabVisits(System.currentTimeMillis());
            saveDatabase();
            network.close();
            files.close();
        });
        ClientSendMessageEvents.ALLOW_CHAT.register(message -> {
            if (!message.startsWith("&")) {
                return true;
            }
            commands.execute(message);
            return false;
        });
    }

    public static PetOwnerClient instance() {
        return instance;
    }

    private void joined(ClientPacketListener connection) {
        var integrated = client.getSingleplayerServer();
        if (integrated != null) {
            Path root = integrated.getWorldPath(LevelResource.ROOT).normalize();
            server = "World: " + root.getFileName();
        } else {
            ServerData info = connection.getServerData();
            SocketAddress address = connection.getConnection().getRemoteAddress();
            if (info != null && !info.ip.isBlank()) {
                server = info.ip.strip().toLowerCase(Locale.ROOT);
            } else if (address instanceof InetSocketAddress inet) {
                server = inet.getHostString().toLowerCase(Locale.ROOT) + ":" + inet.getPort();
            } else {
                server = String.valueOf(address);
            }
        }
        tab.clear();
        tracker.clearWorld();
        captureTab(connection, System.currentTimeMillis());
    }

    private void disconnected() {
        endTabVisits(System.currentTimeMillis());
        if (server != null) {
            network.disconnected(server);
        }
        server = null;
        pendingScreen = null;
        tracker.clearWorld();
        saveDatabase();
    }

    private void tick() {
        if (pendingScreen != null) {
            Supplier<Screen> next = pendingScreen;
            pendingScreen = null;
            client.setScreen(next.get());
        }
        long now = System.currentTimeMillis();
        ticks++;
        if (ticks % 20 == 0 && server != null && client.getConnection() != null) {
            captureTab(client.getConnection(), now);
        }
        if (ticks % 5 == 0) {
            tracker.tick(now);
        }
        network.tick(now);
        if (ticks % 200 == 0) {
            saveDatabase();
        }
    }

    public void tabChanged(ClientPacketListener connection) {
        if (server != null && client.getConnection() == connection) {
            captureTab(connection, System.currentTimeMillis());
        }
    }

    private void captureTab(ClientPacketListener connection, long now) {
        Set<UUID> stillHere = new HashSet<>();
        for (var entry : connection.getOnlinePlayers()) {
            GameProfile profile = entry.getProfile();
            if (profile.name().isBlank()) {
                continue;
            }
            UUID uuid = profile.id();
            stillHere.add(uuid);
            TabVisit previous = tab.get(uuid);
            if (previous != null && previous.profile.equals(profile) && now - previous.writtenAt < TAB_HEARTBEAT) {
                continue;
            }
            String skin = previous != null && previous.profile.equals(profile)
                    ? previous.skin : ProfileNetwork.skinFrom(profile);
            database.observeProfile(uuid, profile.name(), skin, server, now, true);
            tab.put(uuid, new TabVisit(profile, skin, now));
        }
        tab.entrySet().removeIf(entry -> {
            if (stillHere.contains(entry.getKey())) {
                return false;
            }
            finishVisit(entry.getKey(), entry.getValue(), now);
            return true;
        });
    }

    private void endTabVisits(long now) {
        tab.forEach((uuid, visit) -> finishVisit(uuid, visit, now));
        tab.clear();
    }

    private void finishVisit(UUID uuid, TabVisit visit, long now) {
        database.observeProfile(uuid, visit.profile.name(), visit.skin, server, now, true);
    }

    String server() {
        return server;
    }

    String ownerName(UUID uuid) {
        TabVisit visit = tab.get(uuid);
        return visit == null ? database.name(uuid) : visit.profile.name();
    }

    List<UUID> findProfiles(String input) {
        if (PetDatabase.parseUuid(input) == null) {
            List<UUID> found = new ArrayList<>();
            tab.forEach((uuid, player) -> {
                if (input.equalsIgnoreCase(player.profile.name())) {
                    found.add(uuid);
                }
            });
            if (!found.isEmpty()) {
                return found;
            }
        }
        return database.matching(input, server);
    }

    String displayName(UUID uuid) {
        String name = ownerName(uuid);
        return name != null ? name : "UUID " + uuid.toString().substring(0, 8) + "…";
    }

    void open(Supplier<Screen> screen) {
        pendingScreen = screen;
    }

    void configure(Settings.Option option, String value) {
        settings.set(option, value);
        files.save(SETTINGS_FILE, settings.snapshot());
        if (option == Settings.Option.PET_FINDER) {
            tracker.resetAlerts();
        }
        if (option == Settings.Option.ALERTS && value.equalsIgnoreCase("chat")) {
            finderHud.clear();
        }
    }

    void setHudPosition(int x, int y) {
        settings.set(Settings.Option.HUD_X, Integer.toString(x));
        settings.set(Settings.Option.HUD_Y, Integer.toString(y));
        files.save(SETTINGS_FILE, settings.snapshot());
    }

    void saveDatabase() {
        if (database.takeDirty()) {
            files.save(DATABASE_FILE, database.snapshot());
        }
    }

    void info(String message) {
        chat(Component.literal(message).withStyle(ChatFormatting.GRAY));
    }

    void error(String message) {
        chat(Component.literal(message).withStyle(ChatFormatting.RED));
    }

    void chat(Component message) {
        MutableComponent prefix = Component.literal("PetOwner ").withStyle(ChatFormatting.AQUA, ChatFormatting.BOLD);
        client.gui.getChat().addMessage(Component.empty().append(prefix).append(message));
    }

    static String date(long timestamp) {
        return DATE.format(Instant.ofEpochMilli(timestamp));
    }

    public Component label(net.minecraft.world.entity.Entity entity) {
        return tracker.label(entity);
    }

    public float labelScale() {
        return settings.number(Settings.Option.TAG_SCALE) / 100.0F;
    }

    public CompletableFuture<Suggestions> completions(String message, int cursor) {
        return commands.completions(message, cursor);
    }
}
