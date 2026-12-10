package org.sawiq.collins.mc.compat;

import com.mojang.blaze3d.systems.RenderSystem;

/** Draws a screen's video texture, or a Collins panel, in a GUI rectangle (1.21 - 1.21.1). */
public final class GuiPicture {

    private GuiPicture() {
    }

    public static void draw(UiCanvas canvas, ScreenTexture texture, int x1, int y1, int x2, int y2) {
        int w = texture.width();
        int h = texture.height();
        // Panels carry soft edges and shadows; this version's plain blit does not blend on its own.
        RenderSystem.enableBlend();
        RenderSystem.defaultBlendFunc();
        canvas.graphics().blit(texture.id(), x1, y1, x2 - x1, y2 - y1, 0f, 0f, w, h, w, h);
        RenderSystem.disableBlend();
    }
}
