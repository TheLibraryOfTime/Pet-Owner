package pl.petowner;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonParseException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;

final class LocalFiles {
    private static final Logger LOGGER = LoggerFactory.getLogger("PetOwner");
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create();

    final Path directory;
    private final ExecutorService writer = Executors.newSingleThreadExecutor(Thread.ofPlatform()
            .name("PetOwner disk writer").daemon().factory());
    private final Set<String> blocked = new HashSet<>();
    private final Map<String, Object> pending = new ConcurrentHashMap<>();

    LocalFiles(Path directory) {
        this.directory = directory;
    }

    <T> T load(String name, Class<T> type, Supplier<T> defaults) {
        Path path = directory.resolve(name);
        if (Files.notExists(path)) {
            return defaults.get();
        }
        try (Reader reader = Files.newBufferedReader(path, StandardCharsets.UTF_8)) {
            T value = GSON.fromJson(reader, type);
            if (value != null) {
                return value;
            }
            throw new JsonParseException("Empty JSON file");
        } catch (JsonParseException | IOException problem) {
            LOGGER.warn("Cannot read {}. Using defaults for this session.", path, problem);
            try {
                Files.copy(path, path.resolveSibling(name + ".broken-" + System.currentTimeMillis()));
            } catch (IOException copyProblem) {
                blocked.add(name);
                LOGGER.warn("Could not preserve a copy of {}. Saving this file is disabled.", path, copyProblem);
            }
            return defaults.get();
        }
    }

    void save(String name, Object data) {
        if (blocked.contains(name)) {
            return;
        }
        pending.put(name, data);
        writer.execute(() -> writePending(name));
    }

    private void writePending(String name) {
        Object data = pending.remove(name);
        if (data == null) {
            return;
        }
        try {
            write(directory.resolve(name), GSON.toJson(data).getBytes(StandardCharsets.UTF_8));
        } catch (IOException problem) {
            pending.putIfAbsent(name, data);
            LOGGER.warn("Cannot save {}", directory.resolve(name), problem);
        }
    }

    static void write(Path path, byte[] data) throws IOException {
        Files.createDirectories(path.getParent());
        Path temporary = Files.createTempFile(path.getParent(), "petowner-", ".tmp");
        try {
            Files.write(temporary, data);
            try {
                Files.move(temporary, path, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            } catch (AtomicMoveNotSupportedException unsupported) {
                Files.move(temporary, path, StandardCopyOption.REPLACE_EXISTING);
            }
        } finally {
            Files.deleteIfExists(temporary);
        }
    }

    void close() {
        writer.execute(() -> pending.keySet().forEach(this::writePending));
        writer.shutdown();
        try {
            if (!writer.awaitTermination(5, TimeUnit.SECONDS)) {
                LOGGER.warn("PetOwner disk writer did not finish in time.");
            }
        } catch (InterruptedException stopped) {
            Thread.currentThread().interrupt();
        }
    }
}
