package pl.petowner;

import net.minecraft.ChatFormatting;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.HoverEvent;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.resources.Identifier;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.TamableAnimal;
import net.minecraft.world.entity.animal.equine.AbstractHorse;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

final class PetTracker {
    private static final long GROUP_WINDOW = 900;
    private static final long NAME_GRACE = 3500;
    private static final long HORSE_REFRESH = 1000;

    private final PetOwnerClient mod;
    private ClientLevel world;
    private Map<UUID, UUID> horses = Map.of();
    private int worldGeneration;
    private boolean readingHorses;
    private long nextHorseRead;
    private Set<Detection> seen = Set.of();
    private Set<Detection> inFinderRange = Set.of();
    private final Map<Detection, Alert> alerts = new HashMap<>();
    private final Map<Detection, Candidate> pending = new LinkedHashMap<>();
    private long batchAt;
    private long nextAlertCleanup;

    private record Detection(UUID pet, UUID owner) { }
    private record Candidate(String type, long detectedAt) { }
    private record Alert(long time, boolean priority) { }

    PetTracker(PetOwnerClient mod) {
        this.mod = mod;
    }

    void clearWorld() {
        world = null;
        worldGeneration++;
        horses = Map.of();
        nextHorseRead = 0;
        readingHorses = false;
        seen = Set.of();
        resetAlerts();
        if (mod.server() == null) {
            alerts.clear();
        }
    }

    void resetAlerts() {
        inFinderRange = Set.of();
        pending.clear();
        batchAt = 0;
        mod.finderHud.clear();
    }

    private UUID owner(Entity entity) {
        if (entity instanceof TamableAnimal tame && tame.isTame()) {
            var reference = tame.getOwnerReference();
            return reference == null ? null : reference.getUUID();
        }
        if (entity instanceof AbstractHorse horse && horse.isTamed()) {
            var reference = horse.getOwnerReference();
            return reference == null ? horses.get(horse.getUUID()) : reference.getUUID();
        }
        return null;
    }

    Component label(Entity entity) {
        UUID owner = owner(entity);
        if (owner == null || !mod.settings.enabled(Settings.Option.MOB_OWNER) || entity.level() != world
                || mod.client.player == null || entity.isInvisible()
                || !mod.settings.enabled(Settings.Option.TAG_OWN) && owner.equals(mod.client.player.getUUID())) {
            return null;
        }
        int distance = mod.settings.number(Settings.Option.TAG_DISTANCE);
        if (entity.distanceToSqr(mod.client.gameRenderer.getMainCamera().position()) > distance * distance) {
            return null;
        }
        String name = mod.ownerName(owner);
        return Component.literal("Owner: ").withStyle(ChatFormatting.GRAY)
                .append(Component.literal(name == null ? "unknown" : name)
                        .withStyle(name == null ? ChatFormatting.WHITE : ChatFormatting.AQUA));
    }

    void tick(long now) {
        ClientLevel current = mod.client.level;
        if (current != world) {
            clearWorld();
            world = current;
        }
        boolean ownerEnabled = mod.settings.enabled(Settings.Option.MOB_OWNER);
        boolean finderEnabled = mod.settings.enabled(Settings.Option.PET_FINDER);
        if (world == null || mod.server() == null || mod.client.player == null || !ownerEnabled && !finderEnabled) {
            seen = Set.of();
            return;
        }

        UUID self = mod.client.player.getUUID();
        String dimension = world.dimension().identifier().toString();
        boolean record = mod.settings.enabled(Settings.Option.OBSERVATIONS);
        boolean finderOwn = mod.settings.enabled(Settings.Option.FINDER_OWN);
        int radius = mod.settings.number(Settings.Option.FINDER_DISTANCE);
        long cooldown = mod.settings.number(Settings.Option.COOLDOWN) * 1000L;
        int labelRadius = mod.settings.number(Settings.Option.TAG_DISTANCE);
        boolean labelOwn = mod.settings.enabled(Settings.Option.TAG_OWN);
        Set<Detection> currentSeen = new HashSet<>();
        Set<Detection> currentFinderRange = new HashSet<>();
        List<UUID> localHorses = new ArrayList<>();
        boolean canReadHorses = mod.client.getSingleplayerServer() != null && !readingHorses && now >= nextHorseRead;

        for (Entity entity : world.entitiesForRendering()) {
            if (canReadHorses && entity instanceof AbstractHorse horse && horse.isTamed()) {
                localHorses.add(horse.getUUID());
            }
            UUID owner = owner(entity);
            if (owner == null) {
                continue;
            }
            Detection detection = new Detection(entity.getUUID(), owner);
            currentSeen.add(detection);
            double distance = entity.distanceToSqr(mod.client.player);
            boolean own = owner.equals(self);
            boolean priority = mod.database.watched(owner);
            boolean inRange = finderEnabled && (finderOwn || !own || priority)
                    && (radius == 0 || distance <= radius * radius);
            if (inRange) {
                currentFinderRange.add(detection);
            }
            if (record || inRange || ownerEnabled && (labelOwn || !own) && distance <= labelRadius * labelRadius) {
                mod.network.need(owner, mod.server());
            }
            Alert previous = alerts.get(detection);
            boolean newEntry = !inFinderRange.contains(detection) && (previous == null || now - previous.time >= cooldown);
            boolean becamePriority = priority && previous != null && !previous.priority;
            boolean notify = inRange && (newEntry || becamePriority);
            if (record || notify) {
                String type = BuiltInRegistries.ENTITY_TYPE.getKey(entity.getType()).toString();
                if (record) {
                    BlockPos pos = entity.blockPosition();
                    mod.database.observePet(mod.server(), detection.pet, type,
                            new PetDatabase.Sighting(owner, dimension, pos.getX(), pos.getY(), pos.getZ(), now),
                            !seen.contains(detection));
                }
                if (notify && pending.putIfAbsent(detection, new Candidate(type, now)) == null && batchAt == 0) {
                    batchAt = now + GROUP_WINDOW;
                }
            }
        }

        if (canReadHorses) {
            sampleHorses(localHorses, now);
        }
        seen = currentSeen;
        inFinderRange = currentFinderRange;
        if (finderEnabled && batchAt != 0 && now >= batchAt) {
            report(now);
        }
        if (now >= nextAlertCleanup) {
            nextAlertCleanup = now + 60_000;
            alerts.values().removeIf(previous -> now - previous.time >= 3_600_000);
        }
    }

    private void sampleHorses(List<UUID> ids, long now) {
        nextHorseRead = now + HORSE_REFRESH;
        if (ids.isEmpty()) {
            horses = Map.of();
            return;
        }
        var server = mod.client.getSingleplayerServer();
        if (server == null) {
            return;
        }
        var dimension = world.dimension();
        int generation = worldGeneration;
        readingHorses = true;
        server.execute(() -> {
            Map<UUID, UUID> found = new HashMap<>();
            var level = server.getLevel(dimension);
            if (level != null) {
                for (UUID id : ids) {
                    if (level.getEntity(id) instanceof AbstractHorse horse && horse.isTamed()) {
                        var reference = horse.getOwnerReference();
                        if (reference != null) {
                            found.put(id, reference.getUUID());
                        }
                    }
                }
            }
            mod.client.execute(() -> {
                if (generation == worldGeneration) {
                    horses = found;
                    readingHorses = false;
                }
            });
        });
    }

    private void report(long now) {
        Map<UUID, Map<String, Integer>> regular = new LinkedHashMap<>();
        Map<UUID, Map<String, Integer>> priority = new LinkedHashMap<>();
        pending.entrySet().removeIf(entry -> {
            Detection detected = entry.getKey();
            Candidate candidate = entry.getValue();
            boolean watched = mod.database.watched(detected.owner);
            if (!watched && mod.ownerName(detected.owner) == null && now - candidate.detectedAt < NAME_GRACE
                    && mod.settings.enabled(Settings.Option.LOOKUP)) {
                return false;
            }
            Map<UUID, Map<String, Integer>> group = watched ? priority : regular;
            group.computeIfAbsent(detected.owner, ignored -> new LinkedHashMap<>())
                    .merge(candidate.type, 1, Integer::sum);
            alerts.put(detected, new Alert(now, watched));
            return true;
        });
        batchAt = pending.isEmpty() ? 0 : now + GROUP_WINDOW;
        if (!priority.isEmpty()) show(priority, true);
        if (!regular.isEmpty()) show(regular, false);
    }

    private void show(Map<UUID, Map<String, Integer>> group, boolean priority) {
        String channel = mod.settings.get(Settings.Option.ALERTS);
        String title = priority ? "PetFinder · Priority alert" : "PetFinder · Pets detected";
        ChatFormatting color = priority ? ChatFormatting.GOLD : ChatFormatting.AQUA;
        if (!channel.equals("toast")) {
            MutableComponent message = Component.literal(title + "\n").withStyle(color);
            int rows = 0;
            for (var entry : group.entrySet()) {
                if (rows++ >= 5) break;
                UUID uuid = entry.getKey();
                if (rows > 1) message.append("\n");
                message.append(Component.literal(mod.displayName(uuid)).withStyle(style -> style
                        .withColor(color)
                        .withClickEvent(new ClickEvent.SuggestCommand("&profile " + uuid))
                        .withHoverEvent(new HoverEvent.ShowText(Component.literal("Insert profile-opening command")))));
                message.append(Component.empty().append(" · ").append(types(entry.getValue(), 6))
                        .withStyle(ChatFormatting.GRAY));
            }
            if (group.size() > 5) message.append("\n+" + (group.size() - 5) + " owners");
            mod.chat(message);
        }
        if (!channel.equals("chat")) {
            MutableComponent details = Component.empty();
            int rows = 0;
            for (var entry : group.entrySet()) {
                if (rows++ >= 2) break;
                if (rows > 1) details.append("\n");
                details.append(mod.displayName(entry.getKey())).append(" · ").append(types(entry.getValue(), 3));
            }
            if (group.size() > 2) details.append("\n+" + (group.size() - 2) + " owners");
            mod.finderHud.show(title, details, priority);
        }
        if (priority && mod.settings.enabled(Settings.Option.PRIORITY_SOUND)) {
            mod.client.getSoundManager().play(SimpleSoundInstance.forUI(SoundEvents.EXPERIENCE_ORB_PICKUP, 1.15F));
        }
    }

    private static Component types(Map<String, Integer> counts, int limit) {
        MutableComponent text = Component.empty();
        int shown = 0;
        for (var entry : counts.entrySet()) {
            if (shown >= limit) {
                text.append(" +" + (counts.size() - limit));
                break;
            }
            if (shown++ > 0) text.append(", ");
            text.append(typeName(entry.getKey())).append(" ×" + entry.getValue());
        }
        return text;
    }

    static Component typeName(String type) {
        Identifier id = Identifier.tryParse(type);
        return id == null ? Component.literal(type)
                : BuiltInRegistries.ENTITY_TYPE.getOptional(id).map(value -> value.getDescription())
                        .orElse(Component.literal(type));
    }
}
