package org.sawiq.collins.mc.ui.kit;

import java.awt.AlphaComposite;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.awt.image.DataBufferInt;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.IntBuffer;
import java.util.function.Consumer;
import org.lwjgl.system.MemoryUtil;
import org.sawiq.collins.client.media.MediaSession;
import org.sawiq.collins.mc.compat.ScreenTexture;

/**
 * An offscreen picture of a screen's panels at the window's real resolution, kept on the GPU as one texture.
 *
 * <p>Painting goes through Java2D into an ARGB image, then is swizzled into RGBA and uploaded through the same
 * texture path as video frames, so the game only ever sees a textured rectangle. Render thread only.
 */
final class PanelSurface implements AutoCloseable {

    private final ScreenTexture texture = new ScreenTexture();
    private BufferedImage image;
    private ByteBuffer pixels;
    private int width;
    private int height;

    int width() {
        return width;
    }

    int height() {
        return height;
    }

    ScreenTexture texture() {
        return texture;
    }

    /**
     * Clears the picture to transparent, lets {@code painter} draw in surface pixels, then uploads the result.
     * The image is reallocated only when the size changes.
     */
    void paint(int newWidth, int newHeight, double scale, Consumer<Ui> painter) {
        ensureSize(Math.max(1, newWidth), Math.max(1, newHeight));
        Graphics2D g = image.createGraphics();
        try {
            g.setComposite(AlphaComposite.Clear);
            g.fillRect(0, 0, width, height);
            g.setComposite(AlphaComposite.SrcOver);
            painter.accept(new Ui(g, scale));
        } finally {
            g.dispose();
        }
        upload();
    }

    private void ensureSize(int newWidth, int newHeight) {
        if (image != null && width == newWidth && height == newHeight) {
            return;
        }
        freePixels();
        width = newWidth;
        height = newHeight;
        image = new BufferedImage(width, height, BufferedImage.TYPE_INT_ARGB);
        pixels = MemoryUtil.memAlloc(width * height * 4).order(ByteOrder.LITTLE_ENDIAN);
    }

    /** ARGB ints become R, G, B, A bytes: on a little-endian int that is 0xAABBGGRR. */
    private void upload() {
        int[] argb = ((DataBufferInt) image.getRaster().getDataBuffer()).getData();
        IntBuffer out = pixels.asIntBuffer();
        for (int i = 0; i < argb.length; i++) {
            int c = argb[i];
            out.put(i, (c & 0xFF00FF00) | ((c >>> 16) & 0xFF) | ((c & 0xFF) << 16));
        }
        var frame = new MediaSession.VideoFrame(0, MediaSession.PixelFormat.RGBA, width, height, true, true,
                new long[] {MemoryUtil.memAddress(pixels)}, new int[] {width * 4});
        texture.upload(frame);
    }

    private void freePixels() {
        if (pixels != null) {
            MemoryUtil.memFree(pixels);
            pixels = null;
        }
    }

    @Override
    public void close() {
        texture.close();
        freePixels();
        image = null;
    }
}
