package org.sawiq.collins.mc.compat;

import net.minecraft.client.renderer.RenderType;

/** Draws a screen's video texture in a GUI rectangle (1.21.2 - 1.21.5: render type picked per call). */
public final class GuiPicture {

    private GuiPicture() {
    }

    public static void draw(UiCanvas canvas, ScreenTexture texture, int x1, int y1, int x2, int y2) {
        int w = texture.width();
        int h = texture.height();
        canvas.graphics().blit(RenderType::guiTextured, texture.id(), x1, y1, 0f, 0f, x2 - x1, y2 - y1, w, h, w, h);
    }
}
