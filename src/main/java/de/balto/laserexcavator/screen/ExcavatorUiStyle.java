package de.balto.laserexcavator.screen;

import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;

final class ExcavatorUiStyle {
    static final int FRAME = 0xFF111820;
    static final int SCREEN_BG = 0xF01B2430;
    static final int PANEL_BG = 0xEE1B2430;
    static final int PANEL_INNER = 0xEE27323F;
    static final int PANEL_HEADER = 0xFF303B49;
    static final int SLOT_INNER = 0xFF343F4D;

    static final int TEXT = 0xFFF1EBDD;
    static final int MUTED = 0xFFADB5C1;
    static final int ACCENT = 0xFF76D7FF;
    static final int GOLD = 0xFFFFD47A;
    static final int GOOD = 0xFF7CFF9A;
    static final int WARNING = 0xFFFFC96B;
    static final int ERROR = 0xFFFF7A7A;

    static final int DIVIDER = 0xFF465362;
    static final int ACCENT_DIM = 0x664B9AB8;
    static final int BUTTON_BG = 0xEE202A35;
    static final int BUTTON_HOVER = 0xEE2A3744;
    static final int BUTTON_SELECTED = 0xEE263A48;
    static final int BUTTON_TOP = 0xFF455461;
    static final int BUTTON_SHADOW = 0xFF090D12;
    static final int BUTTON_BOTTOM = 0xFF111821;
    static final int BUTTON_PRESSED = 0xFF14202A;
    static final int BUTTON_DISABLED = 0xCC202832;
    static final int BUTTON_DISABLED_TEXT = 0xFF77818E;
    static final int LOCKED_OVERLAY = 0x66111820;

    static final float TITLE_SCALE = 0.85F;
    static final float LABEL_SCALE = 0.80F;
    static final float STATUS_SCALE = 0.82F;

    private ExcavatorUiStyle() {}

    static void drawPanel(GuiGraphicsExtractor graphics, int left, int top, int right, int bottom, int inset, int color) {
        graphics.fill(left, top, right, bottom, FRAME);
        graphics.fill(left + inset, top + inset, right - inset, bottom - inset, color);
    }

    static void drawSlot(GuiGraphicsExtractor graphics, int x, int y) {
        drawSlot(graphics, x, y, FRAME, SLOT_INNER);
    }

    static void drawSlot(GuiGraphicsExtractor graphics, int x, int y, int border, int inner) {
        graphics.fill(x - 1, y - 1, x + 17, y + 17, border);
        graphics.fill(x, y, x + 16, y + 16, inner);
    }

    static void drawSlotGrid(GuiGraphicsExtractor graphics, int x, int y, int columns, int rows, int step) {
        for (int row = 0; row < rows; row++)
            for (int col = 0; col < columns; col++)
                drawSlot(graphics, x + col * step, y + row * step);
    }

    static void drawMeter(GuiGraphicsExtractor graphics, int x, int y, int width, int height,
                          float fraction, int background, int foreground, int highlight) {
        graphics.fill(x, y, x + width, y + height, FRAME);
        graphics.fill(x + 1, y + 1, x + width - 1, y + height - 1, background);
        int filled = Math.max(0, Math.min(width - 2, Math.round((width - 2) * fraction)));
        if (filled > 0) {
            graphics.fill(x + 1, y + 1, x + 1 + filled, y + height - 1, foreground);
            if (highlight != 0 && height >= 4) graphics.fill(x + 1, y + 1, x + 1 + filled, y + 2, highlight);
        }
    }

    static void drawButton(GuiGraphicsExtractor graphics, int x, int y, int w, int h,
                           boolean active, boolean hovered, boolean selected, boolean shadow) {
        int bodyBottom = shadow ? y + h - 1 : y + h;
        int fill = !active ? BUTTON_DISABLED : selected ? BUTTON_SELECTED : hovered ? BUTTON_HOVER : BUTTON_BG;
        int edge = active && (selected || hovered) ? ACCENT : FRAME;

        if (shadow) graphics.fill(x, y + 1, x + w, y + h, BUTTON_SHADOW);
        graphics.fill(x, y, x + w, bodyBottom, edge);
        graphics.fill(x + 1, y + 1, x + w - 1, bodyBottom - 1, fill);

        if (selected) {
            graphics.fill(x + 1, y + 1, x + w - 1, y + 2, BUTTON_PRESSED);
            graphics.fill(x + 1, y + 1, x + 2, bodyBottom - 1, BUTTON_PRESSED);
            graphics.fill(x + 2, bodyBottom - 2, x + w - 1, bodyBottom - 1, BUTTON_TOP);
            graphics.fill(x + w - 2, y + 2, x + w - 1, bodyBottom - 1, BUTTON_TOP);
        } else {
            graphics.fill(x + 2, y + 1, x + w - 2, y + 2, BUTTON_TOP);
            graphics.fill(x + 1, y + 2, x + 2, bodyBottom - 2, BUTTON_TOP);
            graphics.fill(x + 2, bodyBottom - 2, x + w - 1, bodyBottom - 1, BUTTON_BOTTOM);
            graphics.fill(x + w - 2, y + 2, x + w - 1, bodyBottom - 1, BUTTON_BOTTOM);
        }
    }

    static boolean inside(double mouseX, double mouseY, int x, int y, int w, int h) {
        return mouseX >= x && mouseX < x + w && mouseY >= y && mouseY < y + h;
    }

    static void drawCloseButton(GuiGraphicsExtractor graphics, int x, int y, int size, boolean hovered) {
        drawButton(graphics, x, y, size, size, true, hovered, false, false);
        int inset = (size - 4) / 2, end = size - inset - 1, color = hovered ? ACCENT : TEXT;
        for (int i = 0; i <= end - inset; i++) {
            graphics.fill(x + inset + i, y + inset + i, x + inset + i + 1, y + inset + i + 1, color);
            graphics.fill(x + end - i, y + inset + i, x + end - i + 1, y + inset + i + 1, color);
        }
    }

    static void drawLock(GuiGraphicsExtractor graphics, int x, int y, int color) {
        graphics.fill(x + 1, y + 2, x + 6, y + 7, color);
        graphics.fill(x + 2, y, x + 5, y + 1, color);
        graphics.fill(x + 1, y + 1, x + 2, y + 3, color);
        graphics.fill(x + 5, y + 1, x + 6, y + 3, color);
        graphics.fill(x + 3, y + 4, x + 4, y + 6, FRAME);
    }

    static void drawScaledString(GuiGraphicsExtractor graphics, Font font, String text, float x, float y, int color, float scale) {
        graphics.pose().pushMatrix();
        graphics.pose().translate(x, y);
        graphics.pose().scale(scale, scale);
        graphics.text(font, text, 0, 0, color, false);
        graphics.pose().popMatrix();
    }

    static void drawCenteredScaledString(GuiGraphicsExtractor graphics, Font font, String text, float centerX, float y, int color, float scale) {
        drawScaledString(graphics, font, text, centerX - font.width(text) * scale * .5F, y, color, scale);
    }
}
