package org.sawiq.collins.mc.compat;

/** Draws a screen's video texture in a GUI rectangle (1.21.6+: the corner-and-UV blit, same on 26.x). */
public final class GuiPicture {

    private GuiPicture() {
    }

    public static void draw(UiCanvas canvas, ScreenTexture texture, int x1, int y1, int x2, int y2) {
        canvas.graphics().blit(texture.id(), x1, y1, x2, y2, 0f, 1f, 0f, 1f);
    }
}
