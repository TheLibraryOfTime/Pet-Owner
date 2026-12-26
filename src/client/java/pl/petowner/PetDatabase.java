package pl.petowner;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

final class PetDatabase {
    private static final long POSITION_INTERVAL = Duration.ofSeconds(5).toMillis();
    private static final long STILL_INTERVAL = Duration.ofMinutes(1).toMillis();
    private static final long HISTORY_INTERVAL = Duration.ofSeconds(30).toMillis();
    private static final int MAX_MILESTONES = 64;

    Map<UUID, Profile> profiles = new LinkedHashMap<>();
    Map<String, Map<UUID, Pet>> pets = new LinkedHashMap<>();
    Map<UUID, Long> missingUntil = new LinkedHashMap<>();
    List<Watch> watches = new ArrayList<>();
    long lookupPausedUntil;
    private transient boolean dirty;

    static final class Profile {
        String name;
        String skinUrl;
        List<NamePeriod> names = new ArrayList<>();
        Map<String, ServerVisit> servers = new LinkedHashMap<>();
    }

    record NamePeriod(String name, long firstSeen, long lastSeen) { }
    record ServerVisit(String name, long firstSeen, long lastSeen) { }
    record Watch(UUID uuid, String name, String server) { }

    static final class Pet {
        String type;
        Sighting last;
        List<Sighting> milestones = new ArrayList<>();
    }

    record Sighting(UUID owner, String dimension, int x, int y, int z, long time) {
        String coordinates() {
            return x + " " + y + " " + z;
        }

        boolean changedArea(Sighting older) {
            return !owner.equals(older.owner) || !dimension.equals(older.dimension)
                    || Math.abs((long) x - older.x) >= 8 || Math.abs((long) y - older.y) >= 8
                    || Math.abs((long) z - older.z) >= 8;
        }
    }

    record Observation(String server, UUID petId, String type, Sighting position, boolean latest) { }

    void normalize() {
        if (profiles == null) profiles = new LinkedHashMap<>();
        if (pets == null) pets = new LinkedHashMap<>();
        if (watches == null) watches = new ArrayList<>();
        if (missingUntil == null) missingUntil = new LinkedHashMap<>();
    }

    PetDatabase snapshot() {
        PetDatabase copy = new PetDatabase();
        profiles.forEach((uuid, profile) -> {
            Profile saved = new Profile();
            saved.name = profile.name;
            saved.skinUrl = profile.skinUrl;
            saved.names = List.copyOf(profile.names);
            saved.servers = new LinkedHashMap<>(profile.servers);
            copy.profiles.put(uuid, saved);
        });
        pets.forEach((server, entries) -> {
            Map<UUID, Pet> savedEntries = new LinkedHashMap<>();
            entries.forEach((uuid, pet) -> {
                Pet saved = new Pet();
                saved.type = pet.type;
                saved.last = pet.last;
                saved.milestones = List.copyOf(pet.milestones);
                savedEntries.put(uuid, saved);
            });
            copy.pets.put(server, savedEntries);
        });
        copy.watches = List.copyOf(watches);
        copy.missingUntil = new LinkedHashMap<>(missingUntil);
        copy.lookupPausedUntil = lookupPausedUntil;
        return copy;
    }

    String name(UUID uuid) {
        Profile profile = profiles.get(uuid);
        return profile == null ? null : profile.name;
    }

    void observeProfile(UUID uuid, String name, String skinUrl, String server, long now, boolean tab) {
        Profile profile = profiles.computeIfAbsent(uuid, ignored -> new Profile());
        if (tab || profile.name == null) {
            profile.name = name;
            if (!profile.names.isEmpty() && profile.names.getLast().name.equals(name)) {
                NamePeriod last = profile.names.removeLast();
                profile.names.add(new NamePeriod(name, last.firstSeen, Math.max(last.lastSeen, now)));
            } else {
                profile.names.add(new NamePeriod(name, now, now));
            }
        }
        if (skinUrl != null && (tab || profile.skinUrl == null)) {
            profile.skinUrl = skinUrl;
        }
        if (server != null) {
            ServerVisit old = profile.servers.get(server);
            profile.servers.put(server, new ServerVisit(name, old == null ? now : old.firstSeen, now));
        }
        missingUntil.remove(uuid);
        if (tab) bindWatches(uuid, name, server);
        dirty = true;
    }

    void observePet(String server, UUID uuid, String type, Sighting current, boolean entered) {
        Pet pet = pets.computeIfAbsent(server, ignored -> new LinkedHashMap<>())
                .computeIfAbsent(uuid, ignored -> new Pet());
        pet.type = type;
        Sighting last = pet.last;
        boolean ownerOrDimensionChanged = last != null && (!current.owner.equals(last.owner)
                || !current.dimension.equals(last.dimension));
        if (last != null && !entered && !ownerOrDimensionChanged) {
            long elapsed = current.time - last.time;
            if (elapsed < STILL_INTERVAL && (elapsed < POSITION_INTERVAL || !current.changedArea(last))) {
                return;
            }
        }
        pet.last = current;
        Sighting recorded = pet.milestones.isEmpty() ? null : pet.milestones.getLast();
        if (recorded == null || ownerOrDimensionChanged
                || current.time - recorded.time >= HISTORY_INTERVAL && current.changedArea(recorded)) {
            pet.milestones.add(current);
            if (pet.milestones.size() > MAX_MILESTONES) {
                pet.milestones.remove(1);
            }
        }
        dirty = true;
    }

    List<Observation> observations(UUID owner) {
        List<Observation> result = new ArrayList<>();
        pets.forEach((server, entries) -> entries.forEach((petId, pet) -> {
            if (pet.last != null && pet.last.owner.equals(owner)) {
                result.add(new Observation(server, petId, pet.type, pet.last, true));
            }
            for (Sighting place : pet.milestones.reversed()) {
                if (place.owner.equals(owner) && !place.equals(pet.last)) {
                    result.add(new Observation(server, petId, pet.type, place, false));
                }
            }
        }));
        result.sort(Comparator.comparingLong((Observation entry) -> entry.position.time).reversed());
        return result;
    }

    int petCount() {
        return pets.values().stream().mapToInt(Map::size).sum();
    }

    List<UUID> matching(String input, String server) {
        UUID explicit = parseUuid(input);
        if (explicit != null) {
            return List.of(explicit);
        }
        List<UUID> onServer = new ArrayList<>();
        List<UUID> current = new ArrayList<>();
        List<UUID> past = new ArrayList<>();
        profiles.forEach((uuid, profile) -> {
            ServerVisit visit = server == null ? null : profile.servers.get(server);
            if (visit != null && input.equalsIgnoreCase(visit.name)) {
                onServer.add(uuid);
            }
            if (input.equalsIgnoreCase(profile.name)) {
                current.add(uuid);
            }
            if (profile.names.stream().anyMatch(period -> input.equalsIgnoreCase(period.name))) {
                past.add(uuid);
            }
        });
        if (!onServer.isEmpty()) return onServer;
        return current.isEmpty() ? past : current;
    }

    Set<String> nicknames() {
        Set<String> names = new LinkedHashSet<>();
        profiles.values().forEach(profile -> {
            if (profile.name != null) names.add(profile.name);
            profile.names.forEach(period -> names.add(period.name));
        });
        watches.forEach(watch -> names.add(watch.name));
        return names;
    }

    void addWatch(String input, UUID uuid, String server) {
        Watch watch = new Watch(uuid, input, uuid == null ? server : null);
        if (watches.stream().noneMatch(entry -> sameWatch(entry, watch))) {
            watches.add(watch);
            dirty = true;
        }
    }

    int removeWatch(String input, UUID uuid, String server) {
        int before = watches.size();
        watches.removeIf(watch -> {
            if (watch.uuid != null && uuid != null) {
                return uuid.equals(watch.uuid);
            }
            return input.equalsIgnoreCase(watch.name)
                    && (watch.server == null || watch.server.equals(server));
        });
        int removed = before - watches.size();
        dirty |= removed > 0;
        return removed;
    }

    boolean watched(UUID uuid) {
        return watches.stream().anyMatch(watch -> uuid.equals(watch.uuid));
    }

    void bindWatches(UUID uuid, String name, String server) {
        for (int i = 0; i < watches.size(); i++) {
            Watch watch = watches.get(i);
            if (watch.uuid == null && watch.name.equalsIgnoreCase(name)
                    && (watch.server == null || watch.server.equals(server))) {
                if (watched(uuid)) {
                    watches.remove(i--);
                } else {
                    watches.set(i, new Watch(uuid, watch.name, null));
                }
                dirty = true;
            }
        }
    }

    private static boolean sameWatch(Watch left, Watch right) {
        if (left.uuid != null || right.uuid != null) {
            return left.uuid != null && left.uuid.equals(right.uuid);
        }
        return left.name.equalsIgnoreCase(right.name) && Objects.equals(left.server, right.server);
    }

    static UUID parseUuid(String input) {
        if (input.length() != 36) return null;
        try {
            UUID uuid = UUID.fromString(input);
            return uuid.toString().equalsIgnoreCase(input) ? uuid : null;
        } catch (IllegalArgumentException invalid) {
            return null;
        }
    }

    void changed() {
        dirty = true;
    }

    boolean takeDirty() {
        boolean result = dirty;
        dirty = false;
        return result;
    }
}
