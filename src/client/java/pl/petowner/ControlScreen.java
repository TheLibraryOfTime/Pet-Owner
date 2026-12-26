package pl.petowner;

import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.network.chat.Component;

import java.util.Arrays;
import java.util.List;

final class ControlScreen extends PetPanel {
    enum Page { SETTINGS, BLACKLIST }

    private static final List<Settings.Option> OPTIONS = Arrays.stream(Settings.Option.values())
            .filter(option -> option != Settings.Option.HUD_X && option != Settings.Option.HUD_Y)
            .toList();
    private Page selected;
    private EditBox watchName;
    private List<Row> watchRows = List.of();

    ControlScreen(PetOwnerClient mod, Page selected) {
        super(mod, "PetOwner");
        this.selected = selected;
    }

    @Override
    void build() {
        tabs(new String[] {"Settings", "Blacklist"}, selected.ordinal(), choice -> {
            selected = Page.values()[choice];
            page = 0;
            status = "";
            rebuildWidgets();
        });
        if (selected == Page.SETTINGS) {
            button("Edit HUD", left + panelWidth - 143, top + 13, 70, false,
                    () -> mod.client.setScreen(new HudEditorScreen(mod, this)));
            settingsControls();
        } else {
            watchControls();
        }
    }

    private void settingsControls() {
        int y = top + 82;
        paginate(OPTIONS.size(), y, 26);
        for (Settings.Option option : window(OPTIONS)) {
            String current = mod.settings.get(option);
            int x = left + panelWidth - 115;
            if (option.choices.isEmpty()) {
                EditBox field = edit(x, y + 2, 43, option.label, "");
                field.setMaxLength(5);
                field.setValue(current);
                field.setFilter(value -> value.chars().allMatch(Character::isDigit));
                button("Save", x + 47, y, 56, false, () -> change(option, field.getValue()));
            } else {
                button(choiceLabel(current), x, y, 103, current.equals("true"), () -> {
                    int next = (option.choices.indexOf(mod.settings.get(option)) + 1) % option.choices.size();
                    change(option, option.choices.get(next));
                }).setTooltip(Tooltip.create(Component.literal("&config set " + option.key)));
            }
            y += 26;
        }
    }

    private static String choiceLabel(String value) {
        return switch (value) {
            case "true" -> "Enabled";
            case "false" -> "Disabled";
            case "toast" -> "Popup";
            case "chat" -> "Chat";
            case "both" -> "Popup + chat";
            default -> value;
        };
    }

    private void change(Settings.Option option, String value) {
        try {
            mod.configure(option, value);
            status = "Saved: " + option.key + " = " + mod.settings.get(option);
            rebuildWidgets();
        } catch (IllegalArgumentException invalid) {
            status = invalid.getMessage();
        }
    }

    private void watchControls() {
        String draft = watchName == null ? "" : watchName.getValue();
        watchName = edit(left + 15, top + 82, panelWidth - 113, "Nick or UUID", "Player nick or UUID");
        watchName.setMaxLength(36);
        watchName.setValue(draft);
        button("Add alert", left + panelWidth - 91, top + 80, 79, true, this::addWatch);
        watchRows = mod.database.watches.stream().map(watch -> {
            boolean unresolved = watch.uuid() == null;
            Component title = Component.literal(unresolved ? watch.name() : mod.displayName(watch.uuid()));
            String detail = unresolved ? "Waiting for UUID resolution"
                    + (watch.server() == null ? "" : " · " + watch.server()) : watch.uuid().toString();
            return new Row(title, detail, "Remove", () -> {
                mod.database.watches.remove(watch);
                mod.database.changed();
                mod.saveDatabase();
                status = "Removed: " + title.getString();
                rebuildWidgets();
            });
        }).toList();
        rowButtons(watchRows, top + 108);
    }

    private void addWatch() {
        try {
            status = mod.commands.updateWatch(watchName.getValue().strip(), true);
            watchName.setValue("");
            page = 0;
            rebuildWidgets();
        } catch (IllegalArgumentException invalid) {
            status = invalid.getMessage();
        }
    }

    private EditBox edit(int x, int y, int width, String narration, String hint) {
        EditBox field = new EditBox(font, x, y, width, 16, Component.literal(narration));
        field.setHint(Component.literal(hint));
        return addRenderableWidget(field);
    }

    @Override
    public boolean keyPressed(KeyEvent event) {
        if (selected == Page.BLACKLIST && watchName != null && watchName.isFocused() && event.isConfirmation()) {
            addWatch();
            return true;
        }
        return super.keyPressed(event);
    }

    @Override
    void paint(GuiGraphics graphics) {
        text(graphics, "PETOWNER", left + 13, top + 9, panelWidth - 92, ACCENT);
        text(graphics, selected == Page.SETTINGS ? "MobOwner i PetFinder" : "Priority alerts",
                left + 13, top + 24, panelWidth - (selected == Page.SETTINGS ? 163 : 92), TEXT);
        if (selected == Page.SETTINGS) {
            int y = top + 82;
            for (Settings.Option option : window(OPTIONS)) {
                graphics.fill(left + 12, y + 22, left + panelWidth - 12, y + 23, BORDER);
                text(graphics, option.label, left + 15, y + 6, panelWidth - 136, TEXT);
                y += 26;
            }
        } else {
            paintRows(graphics, watchRows, top + 108, "No players on the alert list.");
        }
    }
}
