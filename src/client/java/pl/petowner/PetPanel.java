package pl.petowner;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

import java.util.List;

abstract class PetPanel extends Screen {
    static final int TEXT = 0xffedf5fa;
    static final int MUTED = 0xff9caebd;
    static final int ACCENT = 0xff66e9d3;
    static final int GOLD = 0xffffce77;
    static final int BORDER = 0xff2a4152;

    final PetOwnerClient mod;
    int left;
    int top;
    int panelWidth;
    int bottom;
    int page;
    String status = "";
    private int pageSize;
    private int pageCount;

    record Row(Component title, String detail, String action, Runnable press) {
        Row(Component title, String detail) {
            this(title, detail, "", null);
        }
    }

    PetPanel(PetOwnerClient mod, String title) {
        super(Component.literal(title));
        this.mod = mod;
    }

    @Override
    protected final void init() {
        panelWidth = Math.min(496, width - 18);
        int panelHeight = Math.min(382, height - 18);
        left = (width - panelWidth) / 2;
        top = (height - panelHeight) / 2;
        bottom = top + panelHeight;
        button("Close", left + panelWidth - 66, top + 13, 54, false, this::onClose);
        build();
    }

    abstract void build();

    abstract void paint(GuiGraphics graphics);

    final Button button(String text, int x, int y, int width, boolean selected, Runnable press) {
        return addRenderableWidget(new PanelButton(text, x, y, width, selected, press));
    }

    final void tabs(String[] names, int selected, java.util.function.IntConsumer choose) {
        int gap = 4;
        int tabWidth = (panelWidth - 24 - (names.length - 1) * gap) / names.length;
        for (int i = 0; i < names.length; i++) {
            int index = i;
            button(names[i], left + 12 + i * (tabWidth + gap), top + 48, tabWidth, i == selected,
                    () -> choose.accept(index));
        }
    }

    final int paginate(int total, int startY, int rowHeight) {
        pageSize = Math.max(1, (bottom - 40 - startY) / rowHeight);
        pageCount = Math.max(1, (total + pageSize - 1) / pageSize);
        page = Math.clamp(page, 0, pageCount - 1);
        if (pageCount > 1) {
            button("‹", left + 12, bottom - 30, 23, false, () -> movePage(-1)).active = page > 0;
            button("›", left + 95, bottom - 30, 23, false, () -> movePage(1)).active = page + 1 < pageCount;
        }
        return page * pageSize;
    }

    private void movePage(int change) {
        int next = Math.clamp(page + change, 0, pageCount - 1);
        if (next != page) {
            page = next;
            rebuildWidgets();
        }
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double horizontal, double vertical) {
        if (pageCount > 1 && vertical != 0 && mouseX >= left && mouseX < left + panelWidth
                && mouseY >= top + 75 && mouseY < bottom) {
            movePage(vertical < 0 ? 1 : -1);
            return true;
        }
        return super.mouseScrolled(mouseX, mouseY, horizontal, vertical);
    }

    final <T> List<T> window(List<T> rows) {
        int start = page * pageSize;
        return rows.subList(start, Math.min(rows.size(), start + pageSize));
    }

    final void rowButtons(List<Row> rows, int startY) {
        paginate(rows.size(), startY, 35);
        int y = startY;
        for (Row row : window(rows)) {
            if (row.press != null) {
                Button action = button(row.action, left + panelWidth - 100, y + 6, 82, false, row.press);
                action.setTooltip(Tooltip.create(Component.literal(row.detail)));
            }
            y += 35;
        }
    }

    final void paintRows(GuiGraphics graphics, List<Row> rows, int y, String empty) {
        if (rows.isEmpty()) {
            text(graphics, empty, left + 14, y + 8, panelWidth - 28, MUTED);
            return;
        }
        for (Row row : window(rows)) {
            graphics.fill(left + 12, y, left + panelWidth - 12, y + 31, 0xff172835);
            int room = panelWidth - (row.press == null ? 42 : 124);
            text(graphics, row.title.getString(), left + 20, y + 5, room, TEXT);
            text(graphics, row.detail, left + 20, y + 18, room, MUTED);
            y += 35;
        }
    }

    final void text(GuiGraphics graphics, String value, int x, int y, int maxWidth, int color) {
        graphics.drawString(font, font.plainSubstrByWidth(value, Math.max(1, maxWidth)), x, y, color, false);
    }

    @Override
    public final void render(GuiGraphics graphics, int mouseX, int mouseY, float delta) {
        graphics.fill(0, 0, width, height, 0xa0000b12);
        graphics.fill(left - 1, top - 1, left + panelWidth + 1, bottom + 1, BORDER);
        graphics.fill(left, top, left + panelWidth, bottom, 0xff0f1b25);
        graphics.fill(left, top, left + 3, top + 43, ACCENT);
        graphics.fill(left, top + 43, left + panelWidth, top + 44, BORDER);
        graphics.fill(left + 12, bottom - 36, left + panelWidth - 12, bottom - 35, BORDER);
        paint(graphics);
        if (pageCount > 1) {
            graphics.drawCenteredString(font, (page + 1) + " / " + pageCount, left + 65, bottom - 23, MUTED);
        }
        if (!status.isEmpty()) {
            int x = left + (pageCount > 1 ? 126 : 14);
            text(graphics, status, x, bottom - 23, left + panelWidth - x - 12, GOLD);
        }
        super.render(graphics, mouseX, mouseY, delta);
    }

    @Override
    public final void renderBackground(GuiGraphics graphics, int mouseX, int mouseY, float delta) {
    }

    @Override
    public final boolean isPauseScreen() {
        return false;
    }

    private static final class PanelButton extends Button {
        private final boolean selected;

        PanelButton(String text, int x, int y, int width, boolean selected, Runnable press) {
            super(x, y, width, 20, Component.literal(text), button -> press.run(), DEFAULT_NARRATION);
            this.selected = selected;
        }

        @Override
        protected void renderContents(GuiGraphics graphics, int mouseX, int mouseY, float delta) {
            var font = Minecraft.getInstance().font;
            int outline = selected || active && isHoveredOrFocused() ? ACCENT : BORDER;
            graphics.fill(getX(), getY(), getRight(), getBottom(), outline);
            graphics.fill(getX() + 1, getY() + 1, getRight() - 1, getBottom() - 1,
                    selected ? 0xff214b4a : isHoveredOrFocused() && active ? 0xff263c4b : 0xff192a37);
            String label = font.plainSubstrByWidth(getMessage().getString(), getWidth() - 8);
            graphics.drawCenteredString(font, label, getX() + getWidth() / 2, getY() + 6, active ? TEXT : MUTED);
        }
    }
}
