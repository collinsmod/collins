package org.sawiq.collins.mc.compat;

import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

/**
 * Base for Collins GUI screens: subclasses draw through {@link UiCanvas} and never touch the version's own
 * render method (1.21.9 - 1.21.10 {@code render(GuiGraphics, ...)}).
 */
public abstract class CollinsScreen extends Screen {

    protected CollinsScreen(Component title) {
        super(title);
    }

    @Override
    public void render(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        UiCanvas canvas = new UiCanvas(graphics);
        drawBehindWidgets(canvas);
        super.render(graphics, mouseX, mouseY, partialTick);
        drawOverWidgets(canvas);
    }

    /** Panels and backgrounds under the buttons. */
    protected void drawBehindWidgets(UiCanvas canvas) {
    }

    /** Labels and messages over everything else. */
    protected void drawOverWidgets(UiCanvas canvas) {
    }
}
