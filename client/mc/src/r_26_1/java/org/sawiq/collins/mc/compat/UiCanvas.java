package org.sawiq.collins.mc.compat;

import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;

/** The few GUI drawing calls Collins screens use (26.1+ {@link GuiGraphicsExtractor}). Text is drawn without shadow. */
public record UiCanvas(GuiGraphicsExtractor graphics) {

    public void fill(int x1, int y1, int x2, int y2, int argb) {
        graphics.fill(x1, y1, x2, y2, argb);
    }

    public void text(Font font, String text, int x, int y, int argb) {
        graphics.text(font, text, x, y, argb, false);
    }

    /** Clips everything drawn until {@link #unclip()} to the rectangle. */
    public void clip(int x1, int y1, int x2, int y2) {
        graphics.enableScissor(x1, y1, x2, y2);
    }

    public void unclip() {
        graphics.disableScissor();
    }
}
