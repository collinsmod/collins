package org.sawiq.collins.mc.compat;

import net.minecraft.client.gui.GuiGraphicsExtractor;

/** The few GUI drawing calls Collins screens use (26.1+ {@link GuiGraphicsExtractor}). */
public record UiCanvas(GuiGraphicsExtractor graphics) {

    public void fill(int x1, int y1, int x2, int y2, int argb) {
        graphics.fill(x1, y1, x2, y2, argb);
    }
}
