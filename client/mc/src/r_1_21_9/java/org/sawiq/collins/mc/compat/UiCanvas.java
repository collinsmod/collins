package org.sawiq.collins.mc.compat;

import net.minecraft.client.gui.GuiGraphics;

/** The few GUI drawing calls Collins screens use (1.21.9 - 1.21.10 {@link GuiGraphics}). */
public record UiCanvas(GuiGraphics graphics) {

    public void fill(int x1, int y1, int x2, int y2, int argb) {
        graphics.fill(x1, y1, x2, y2, argb);
    }
}
