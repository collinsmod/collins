package org.sawiq.collins.mc.compat;

import com.mojang.blaze3d.platform.GlStateManager;
import com.mojang.blaze3d.systems.RenderSystem;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.resources.ResourceLocation;
import org.lwjgl.opengl.GL11;
import org.sawiq.collins.client.media.MediaSession;

/**
 * One RGBA texture a screen's video is uploaded into (1.21 - 1.21.4: plain OpenGL textures).
 *
 * <p>Frames go straight from the decoder's buffer into the GL texture with {@code glTexSubImage2D}, so there is
 * no copy through a {@code NativeImage}. Render thread only.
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

    /** Uploads an RGBA frame to the GPU. */
    public void upload(MediaSession.VideoFrame frame) {
        if (frame.format() != MediaSession.PixelFormat.RGBA) {
            return;
        }
        RenderSystem.assertOnRenderThread();
        ensureSize(frame.width(), frame.height());
        GlStateManager._bindTexture(texture.getId());
        GlStateManager._pixelStore(GL11.GL_UNPACK_ROW_LENGTH, frame.strides()[0] / 4);
        GlStateManager._pixelStore(GL11.GL_UNPACK_SKIP_PIXELS, 0);
        GlStateManager._pixelStore(GL11.GL_UNPACK_SKIP_ROWS, 0);
        GlStateManager._pixelStore(GL11.GL_UNPACK_ALIGNMENT, 4);
        GlStateManager._texSubImage2D(GL11.GL_TEXTURE_2D, 0, 0, 0, frame.width(), frame.height(), GL11.GL_RGBA,
                GL11.GL_UNSIGNED_BYTE, frame.planes()[0]);
        GlStateManager._pixelStore(GL11.GL_UNPACK_ROW_LENGTH, 0);
    }

    private void ensureSize(int newWidth, int newHeight) {
        if (texture != null && width == newWidth && height == newHeight) {
            return;
        }
        releaseTexture();
        texture = new DynamicTexture(newWidth, newHeight, false);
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
