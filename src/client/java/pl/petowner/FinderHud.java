package pl.petowner;

import net.minecraft.client.DeltaTracker;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.network.chat.Component;
import net.minecraft.util.FormattedCharSequence;

import java.util.concurrent.TimeUnit;

final class FinderHud {
    static final int MARGIN = 6;
    static final int CARD_HEIGHT = 64;
    private static final int GAP = 4;
    private static final int POSITION_STEPS = 1000;
    private static final Card PREVIEW_PRIORITY = new Card("PetFinder · Priority alert",
            Component.literal("Luna · wolf ×2"), true, 0);
    private static final Card PREVIEW_NORMAL = new Card("PetFinder · Pets detected",
            Component.literal("Alex · cat ×1, parrot ×1"), false, 0);

    private final PetOwnerClient mod;
    private Card priorityCard;
    private Card normalCard;

    private record Card(String title, Component details, boolean priority, long until) { }

    record Layout(int x, int y, int width, int secondY) {
        boolean contains(double mouseX, double mouseY, int cardY) {
            return mouseX >= x && mouseX < x + width && mouseY >= cardY && mouseY < cardY + CARD_HEIGHT;
        }
    }

    FinderHud(PetOwnerClient mod) {
        this.mod = mod;
    }

    void show(String title, Component details, boolean priority) {
        double multiplier = mod.client.getToastManager().getNotificationDisplayTimeMultiplier();
        long duration = TimeUnit.MILLISECONDS.toNanos((long) ((priority ? 4800 : 3800) * multiplier));
        Card card = new Card(title, details, priority, System.nanoTime() + duration);
        if (priority) {
            priorityCard = card;
        } else {
            normalCard = card;
        }
    }

    void clear() {
        priorityCard = null;
        normalCard = null;
    }

    void render(GuiGraphics graphics, DeltaTracker tickCounter) {
        if (mod.client.screen instanceof HudEditorScreen) {
            return;
        }
        long now = System.nanoTime();
        if (priorityCard != null && now - priorityCard.until >= 0) priorityCard = null;
        if (normalCard != null && now - normalCard.until >= 0) normalCard = null;
        Card first = priorityCard == null ? normalCard : priorityCard;
        if (first == null) {
            return;
        }
        Layout layout = layout(graphics.guiWidth(), graphics.guiHeight(),
                mod.settings.number(Settings.Option.HUD_X), mod.settings.number(Settings.Option.HUD_Y));
        draw(graphics, mod.client.font, layout, layout.y, first);
        if (priorityCard != null && normalCard != null) {
            draw(graphics, mod.client.font, layout, layout.secondY, normalCard);
        }
    }

    static void drawPreview(GuiGraphics graphics, Font font, Layout layout) {
        draw(graphics, font, layout, layout.y, PREVIEW_PRIORITY);
        draw(graphics, font, layout, layout.secondY, PREVIEW_NORMAL);
    }

    private static void draw(GuiGraphics graphics, Font font, Layout layout, int y, Card card) {
        int x = layout.x;
        int right = x + layout.width;
        int accent = card.priority ? PetPanel.GOLD : PetPanel.ACCENT;
        graphics.fill(x, y, right, y + CARD_HEIGHT, PetPanel.BORDER);
        graphics.fill(x + 1, y + 1, right - 1, y + CARD_HEIGHT - 1, 0xff111e29);
        graphics.fill(x, y, x + 3, y + CARD_HEIGHT, accent);
        int textWidth = Math.max(1, layout.width - 22);
        graphics.drawString(font, font.plainSubstrByWidth(card.title, textWidth), x + 10, y + 8, accent, false);
        int lineY = y + 21;
        for (FormattedCharSequence line : font.split(card.details, textWidth)) {
            if (lineY + 9 > y + CARD_HEIGHT) break;
            graphics.drawString(font, line, x + 10, lineY, PetPanel.TEXT, false);
            lineY += 10;
        }
    }

    static Layout layout(int screenWidth, int screenHeight, int x, int y) {
        int width = Math.min(224, Math.max(1, screenWidth - 2 * MARGIN));
        int travelX = travel(screenWidth, width);
        int travelY = travel(screenHeight, CARD_HEIGHT);
        int left = MARGIN + Math.round(travelX * x / (float) POSITION_STEPS);
        int top = MARGIN + Math.round(travelY * y / (float) POSITION_STEPS);
        int second = top + CARD_HEIGHT + GAP <= MARGIN + travelY ? top + CARD_HEIGHT + GAP
                : Math.max(MARGIN, top - CARD_HEIGHT - GAP);
        return new Layout(left, top, width, second);
    }

    static int relativePosition(double coordinate, int screenSize, int cardSize) {
        int travel = travel(screenSize, cardSize);
        return travel == 0 ? 0 : (int) Math.round(Math.clamp((coordinate - MARGIN) / travel, 0, 1)
                * POSITION_STEPS);
    }

    private static int travel(int screenSize, int cardSize) {
        return Math.max(0, screenSize - cardSize - 2 * MARGIN);
    }
}
