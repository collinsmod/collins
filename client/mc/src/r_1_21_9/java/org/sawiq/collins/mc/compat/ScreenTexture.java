package org.sawiq.collins.mc.compat;

import com.mojang.blaze3d.platform.NativeImage;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.resources.ResourceLocation;
import org.lwjgl.system.MemoryUtil;
import org.sawiq.collins.client.media.MediaSession;

/**
 * One RGBA texture a screen's video is uploaded into (1.21.9 - 1.21.10 texture API).
 *
 * <p>Render thread only. The texture is recreated when the video size changes and released with {@link #close()}.
 */
public final class ScreenTexture implements AutoCloseable {

    private static int counter;

    private final ResourceLocation id;
    private DynamicTexture texture;
    private int width;
    private int height;

    public ScreenTexture() {
        this.id = ResourceLocation.fromNamespaceAndPath("collins", "screen/" + counter++);
    }

    ResourceLocation id() {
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

    /** Copies an RGBA frame into the texture and uploads it to the GPU. */
    public void upload(MediaSession.VideoFrame frame) {
        if (frame.format() != MediaSession.PixelFormat.RGBA) {
            return;
        }
        ensureSize(frame.width(), frame.height());
        NativeImage pixels = texture.getPixels();
        long destination = pixels.getPointer();
        long rowBytes = (long) frame.width() * 4;
        long source = frame.planes()[0];
        int stride = frame.strides()[0];
        if (stride == rowBytes) {
            MemoryUtil.memCopy(source, destination, rowBytes * frame.height());
        } else {
            for (int row = 0; row < frame.height(); row++) {
                MemoryUtil.memCopy(source + (long) row * stride, destination + row * rowBytes, rowBytes);
            }
        }
        texture.upload();
    }

    private void ensureSize(int newWidth, int newHeight) {
        if (texture != null && width == newWidth && height == newHeight) {
            return;
        }
        releaseTexture();
        texture = new DynamicTexture(() -> "collins screen", newWidth, newHeight, true);
        width = newWidth;
        height = newHeight;
        Minecraft.getInstance().getTextureManager().register(id, texture);
    }

    private void releaseTexture() {
        if (texture != null) {
            Minecraft.getInstance().getTextureManager().release(id);
            texture = null;
        }
    }

    @Override
    public void close() {
        releaseTexture();
    }
}
