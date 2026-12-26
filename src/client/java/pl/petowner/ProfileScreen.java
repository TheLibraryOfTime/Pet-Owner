package pl.petowner;

import com.mojang.blaze3d.platform.NativeImage;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.PlayerFaceRenderer;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.client.resources.DefaultPlayerSkin;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

final class ProfileScreen extends PetPanel {
    private static final String[] TABS = {"Overview", "Name history", "Pets"};
    private final UUID uuid;
    private final Identifier textureId;
    private int tab;
    private String filter;
    private List<Row> rows = List.of();
    private List<String> servers = List.of();
    private int rowStart;
    private boolean hasAvatar;
    private boolean legacyAvatar;
    private String requestedSkin;

    ProfileScreen(PetOwnerClient mod, UUID uuid) {
        super(mod, "Player profile");
        this.uuid = uuid;
        textureId = Identifier.fromNamespaceAndPath("petowner", "profile/" + uuid);
    }

    @Override
    void build() {
        tabs(TABS, tab, choice -> {
            tab = choice;
            page = 0;
            status = "";
            rebuildWidgets();
        });
        rowStart = top + 79;
        PetDatabase.Profile profile = mod.database.profiles.get(uuid);
        if (tab == 0) {
            button("Copy UUID", left + panelWidth - 97, rowStart, 85, false,
                    () -> copy(uuid.toString(), "Copied UUID"));
            rowStart += 47;
            rows = serverRows(profile);
        } else if (tab == 1) {
            rows = nameRows(profile);
        } else {
            List<PetDatabase.Observation> observations = mod.database.observations(uuid);
            servers = observations.stream().map(PetDatabase.Observation::server).distinct().sorted().toList();
            if (filter != null && !servers.contains(filter)) filter = null;
            String label = "Server: " + (filter == null ? "All" : filter);
            button(label, left + 12, rowStart, panelWidth - 24, filter != null, this::nextServer)
                    .setTooltip(Tooltip.create(Component.literal("Click to switch server")));
            rowStart += 26;
            rows = petRows(observations);
        }
        rowButtons(rows, rowStart);
    }

    private static List<Row> serverRows(PetDatabase.Profile profile) {
        if (profile == null) return List.of();
        return profile.servers.entrySet().stream()
                .sorted(Comparator.comparingLong(entry -> -entry.getValue().lastSeen()))
                .map(entry -> new Row(Component.literal(entry.getKey() + " · " + entry.getValue().name()),
                        range(entry.getValue().firstSeen(), entry.getValue().lastSeen())))
                .toList();
    }

    private static List<Row> nameRows(PetDatabase.Profile profile) {
        if (profile == null) return List.of();
        return profile.names.reversed().stream().map(period -> new Row(Component.literal(period.name()),
                range(period.firstSeen(), period.lastSeen()))).toList();
    }

    private static String range(long first, long last) {
        return PetOwnerClient.date(first) + (first == last ? "" : " – " + PetOwnerClient.date(last));
    }

    private List<Row> petRows(List<PetDatabase.Observation> observations) {
        List<Row> result = new ArrayList<>();
        for (PetDatabase.Observation observation : observations) {
            if (filter != null && !filter.equals(observation.server())) {
                continue;
            }
            PetDatabase.Sighting sighting = observation.position();
            Component title = Component.empty().append(PetTracker.typeName(observation.type()))
                    .append(" · " + sighting.coordinates() + (observation.latest() ? " · latest" : ""));
            String dimension = sighting.dimension().replaceFirst("^minecraft:", "");
            String detail = PetOwnerClient.date(sighting.time()) + " · " + dimension + " · " + observation.server();
            result.add(new Row(title, detail, "Copy XYZ", () -> copy(sighting.coordinates(),
                    "Copied XYZ: " + sighting.coordinates())));
        }
        return result;
    }

    private void nextServer() {
        int position = filter == null ? -1 : servers.indexOf(filter);
        filter = position + 1 >= servers.size() ? null : servers.get(position + 1);
        page = 0;
        status = "";
        rebuildWidgets();
    }

    private void copy(String text, String feedback) {
        mod.client.keyboardHandler.setClipboard(text);
        status = feedback;
    }

    @Override
    void paint(GuiGraphics graphics) {
        paintAvatar(graphics);
        text(graphics, "PLAYER PROFILE", left + 50, top + 10, panelWidth - 124, ACCENT);
        text(graphics, mod.displayName(uuid), left + 50, top + 25, panelWidth - 124, TEXT);
        if (tab == 0) {
            text(graphics, "UUID", left + 14, top + 84, panelWidth - 118, ACCENT);
            text(graphics, uuid.toString(), left + 14, top + 100, panelWidth - 28, MUTED);
            text(graphics, "OBSERVED SERVERS", left + 14, top + 113, panelWidth - 28, ACCENT);
        }
        String empty = switch (tab) {
            case 1 -> "No saved nick history.";
            case 2 -> "No saved pet observations.";
            default -> "No saved server visits.";
        };
        paintRows(graphics, rows, rowStart, empty);
    }

    private void paintAvatar(GuiGraphics graphics) {
        int x = left + 13;
        int y = top + 8;
        int size = 28;
        Identifier texture = hasAvatar ? textureId : DefaultPlayerSkin.getDefaultTexture();
        graphics.fill(x - 1, y - 1, x + size + 1, y + size + 1, BORDER);
        if (hasAvatar && legacyAvatar) {
            graphics.blit(RenderPipelines.GUI_TEXTURED, texture, x, y, 8, 8, size, size, 8, 8, 64, 32);
            graphics.blit(RenderPipelines.GUI_TEXTURED, texture, x, y, 40, 8, size, size, 8, 8, 64, 32);
        } else {
            PlayerFaceRenderer.draw(graphics, texture, x, y, size, true, false, 0xffffffff);
        }
    }

    @Override
    public void tick() {
        PetDatabase.Profile profile = mod.database.profiles.get(uuid);
        String skin = profile == null ? null : profile.skinUrl;
        if (mod.settings.enabled(Settings.Option.SKINS) && skin != null && !Objects.equals(skin, requestedSkin)) {
            requestedSkin = skin;
            mod.network.skin(skin).thenAccept(data -> mod.client.execute(() -> loadAvatar(skin, data)));
        }
    }

    private void loadAvatar(String skin, byte[] data) {
        if (data == null || mod.client.screen != this || !skin.equals(requestedSkin)) {
            return;
        }
        try {
            NativeImage image = NativeImage.read(data);
            legacyAvatar = image.getHeight() < image.getWidth();
            mod.client.getTextureManager().register(textureId, new DynamicTexture(() -> "PetOwner avatar", image));
            hasAvatar = true;
        } catch (IOException ignored) {
        }
    }

    @Override
    public void removed() {
        if (hasAvatar) {
            mod.client.getTextureManager().release(textureId);
            hasAvatar = false;
        }
        requestedSkin = null;
        super.removed();
    }
}
