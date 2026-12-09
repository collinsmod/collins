package org.sawiq.collins.mc.compat;

/** Draws a screen's video texture in a GUI rectangle (1.21 - 1.21.1). */
public final class GuiPicture {

    private GuiPicture() {
    }

    public static void draw(UiCanvas canvas, ScreenTexture texture, int x1, int y1, int x2, int y2) {
        int w = texture.width();
        int h = texture.height();
        canvas.graphics().blit(texture.id(), x1, y1, x2 - x1, y2 - y1, 0f, 0f, w, h, w, h);
    }
}
