package org.sawiq.collins.mc.compat;

import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.network.chat.Component;

/** The few GUI drawing calls Collins screens use (26.1+ {@link GuiGraphicsExtractor}). */
public record UiCanvas(GuiGraphicsExtractor graphics) {

    public void fill(int x1, int y1, int x2, int y2, int argb) {
        graphics.fill(x1, y1, x2, y2, argb);
    }

    public void text(Font font, Component text, int x, int y, int argb) {
        graphics.text(font, text, x, y, argb);
    }

    public void text(Font font, String text, int x, int y, int argb) {
        graphics.text(font, text, x, y, argb);
    }

    public void centeredText(Font font, Component text, int x, int y, int argb) {
        graphics.centeredText(font, text, x, y, argb);
    }
}
