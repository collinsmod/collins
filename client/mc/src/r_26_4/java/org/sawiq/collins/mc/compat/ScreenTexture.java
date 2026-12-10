package org.sawiq.collins.mc.compat;

import java.nio.ByteBuffer;
import net.minecraft.resources.Identifier;
import org.lwjgl.system.MemoryUtil;
import org.sawiq.collins.client.media.MediaSession;

/**
 * One RGBA texture a screen's video is uploaded into (26.4 texture providers).
 *
 * <p>Frames are copied into a staging buffer the texture owns before the GPU write, the same single copy older
 * versions make into a NativeImage. Render thread only; recreated when the video size changes.
 */
public final class ScreenTexture implements AutoCloseable {

    private static int counter;

    private final Identifier id;
    private ExternalTexture texture;
    private ByteBuffer staging;
    private int width;
    private int height;

    public ScreenTexture() {
        this.id = Identifier.fromNamespaceAndPath("collins", "screen/" + counter++);
    }

    Identifier id() {
        return id;
    }

    public boolean hasPicture() {
        return texture != null;
    }

    public int width() {
        return width;
    }

    public int height() {
        return height;
    }

    /** Uploads an RGBA frame to the GPU. */
    public void upload(MediaSession.VideoFrame frame) {
        if (frame.format() != MediaSession.PixelFormat.RGBA) {
            return;
        }
        ensureSize(frame.width(), frame.height());
        long rowBytes = (long) frame.width() * 4;
        long source = frame.planes()[0];
        int stride = frame.strides()[0];
        long destination = MemoryUtil.memAddress(staging);
        if (stride == rowBytes) {
            MemoryUtil.memCopy(source, destination, rowBytes * frame.height());
        } else {
            for (int row = 0; row < frame.height(); row++) {
                MemoryUtil.memCopy(source + (long) row * stride, destination + row * rowBytes, rowBytes);
            }
        }
        texture.write(staging);
    }

    private void ensureSize(int newWidth, int newHeight) {
        if (texture != null && width == newWidth && height == newHeight) {
            return;
        }
        release();
        texture = new ExternalTexture(id, "collins screen", newWidth, newHeight);
        staging = MemoryUtil.memAlloc(newWidth * newHeight * 4);
        width = newWidth;
        height = newHeight;
    }

    private void release() {
        if (texture != null) {
            texture.close();
            texture = null;
        }
        if (staging != null) {
            MemoryUtil.memFree(staging);
            staging = null;
        }
    }

    @Override
    public void close() {
        release();
    }
}
