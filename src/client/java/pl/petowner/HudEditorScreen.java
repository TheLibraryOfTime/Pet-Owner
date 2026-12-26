package pl.petowner;

import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.Component;
import org.lwjgl.glfw.GLFW;

final class HudEditorScreen extends Screen {
    private final PetOwnerClient mod;
    private final Screen parent;
    private int x;
    private int y;
    private boolean dragging;
    private double offsetX;
    private double offsetY;

    HudEditorScreen(PetOwnerClient mod, Screen parent) {
        super(Component.literal("PetFinder HUD Editor"));
        this.mod = mod;
        this.parent = parent;
        x = mod.settings.number(Settings.Option.HUD_X);
        y = mod.settings.number(Settings.Option.HUD_Y);
    }

    @Override
    protected void init() {
        int buttonY = height - 31;
        addRenderableWidget(Button.builder(Component.literal("Restore defaults"), button -> {
            x = Integer.parseInt(Settings.Option.HUD_X.defaultValue);
            y = Integer.parseInt(Settings.Option.HUD_Y.defaultValue);
            mod.setHudPosition(x, y);
        }).bounds(width / 2 - 106, buttonY, 112, 20).build());
        addRenderableWidget(Button.builder(Component.literal("Done"), button -> onClose())
                .bounds(width / 2 + 12, buttonY, 94, 20).build());
    }

    @Override
    public void render(GuiGraphics graphics, int mouseX, int mouseY, float delta) {
        graphics.fill(0, 0, width, height, 0x80000b12);
        graphics.drawString(font, "HUD EDITOR", 10, 10, PetPanel.ACCENT);
        FinderHud.Layout layout = layout();
        FinderHud.drawPreview(graphics, font, layout);
        if (dragging || layout.contains(mouseX, mouseY, layout.y()) || layout.contains(mouseX, mouseY, layout.secondY())) {
            graphics.renderOutline(layout.x() - 1, layout.y() - 1, layout.width() + 2,
                    FinderHud.CARD_HEIGHT + 2, PetPanel.ACCENT);
        }
        graphics.drawCenteredString(font, "Drag the notifications. Position is saved on release.",
                width / 2, height - 46, PetPanel.TEXT);
        super.render(graphics, mouseX, mouseY, delta);
    }

    @Override
    public void renderBackground(GuiGraphics graphics, int mouseX, int mouseY, float delta) {
    }

    @Override
    public boolean mouseClicked(MouseButtonEvent event, boolean doubleClick) {
        if (super.mouseClicked(event, doubleClick)) return true;
        FinderHud.Layout layout = layout();
        if (event.button() == GLFW.GLFW_MOUSE_BUTTON_LEFT
                && (layout.contains(event.x(), event.y(), layout.y())
                || layout.contains(event.x(), event.y(), layout.secondY()))) {
            dragging = true;
            offsetX = event.x() - layout.x();
            offsetY = event.y() - layout.y();
            return true;
        }
        return false;
    }

    @Override
    public boolean mouseDragged(MouseButtonEvent event, double deltaX, double deltaY) {
        if (!dragging || event.button() != GLFW.GLFW_MOUSE_BUTTON_LEFT) {
            return super.mouseDragged(event, deltaX, deltaY);
        }
        x = FinderHud.relativePosition(event.x() - offsetX, width, layout().width());
        y = FinderHud.relativePosition(event.y() - offsetY, height, FinderHud.CARD_HEIGHT);
        return true;
    }

    @Override
    public boolean mouseReleased(MouseButtonEvent event) {
        if (dragging && event.button() == GLFW.GLFW_MOUSE_BUTTON_LEFT) {
            dragging = false;
            mod.setHudPosition(x, y);
            return true;
        }
        return super.mouseReleased(event);
    }

    private FinderHud.Layout layout() {
        return FinderHud.layout(width, height, x, y);
    }

    @Override
    public void onClose() {
        if (dragging) mod.setHudPosition(x, y);
        mod.client.setScreen(parent);
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }
}
