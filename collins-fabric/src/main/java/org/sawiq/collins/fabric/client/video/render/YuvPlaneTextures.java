package org.sawiq.collins.fabric.client.video.render;

import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL12;
import org.lwjgl.opengl.GL30;

import java.nio.ByteBuffer;

/**
 * Manages three single-channel (R8) OpenGL textures for YUV 4:2:0 frame data.
 *
 * <p>The Y plane is full-resolution ({@code width × height}), while the U and V
 * planes are half-resolution ({@code width/2 × height/2}) per the I420 spec.</p>
 *
 * <p>Uses raw LWJGL calls — consistent with {@code AsyncTextureUploader}.
 * All methods must be called on the render thread.</p>
 */
public final class YuvPlaneTextures {

    private int yTexId = 0;
    private int uTexId = 0;
    private int vTexId = 0;

    private int yWidth = 0;
    private int yHeight = 0;
    private int uvWidth = 0;
    private int uvHeight = 0;

    private boolean initialized = false;

    public boolean isInitialized() {
        return initialized && yTexId > 0;
    }

    public int yTexId() { return yTexId; }
    public int uTexId() { return uTexId; }
    public int vTexId() { return vTexId; }

    public int yWidth() { return yWidth; }
    public int yHeight() { return yHeight; }

    /**
     * Creates (or recreates) the three R8 textures for the given video dimensions.
     * Must be called on the render thread.
     */
    public void init(int videoW, int videoH) {
        if (initialized && yWidth == videoW && yHeight == videoH) return;

        destroy();

        yWidth = videoW;
        yHeight = videoH;
        uvWidth = (videoW + 1) / 2;
        uvHeight = (videoH + 1) / 2;

        yTexId = createR8Texture(yWidth, yHeight);
        uTexId = createR8Texture(uvWidth, uvHeight);
        vTexId = createR8Texture(uvWidth, uvHeight);

        initialized = true;
    }

    private int createR8Texture(int width, int height) {
        int texId = GL11.glGenTextures();
        GL11.glBindTexture(GL11.GL_TEXTURE_2D, texId);

        // GL_R8 internal format, GL_RED pixel format, GL_UNSIGNED_BYTE
        GL11.glTexImage2D(
                GL11.GL_TEXTURE_2D, 0, GL30.GL_R8,
                width, height, 0,
                GL11.GL_RED, GL11.GL_UNSIGNED_BYTE, (ByteBuffer) null
        );

        GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MIN_FILTER, GL11.GL_LINEAR);
        GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MAG_FILTER, GL11.GL_LINEAR);
        GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_S, GL12.GL_CLAMP_TO_EDGE);
        GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_T, GL12.GL_CLAMP_TO_EDGE);

        return texId;
    }

    /**
     * Uploads YUV 4:2:0 frame data to the three plane textures using the
     * provided async PBO uploader.
     *
     * @param pbo     the async uploader for stall-free transfers
     * @param yData   luma plane, {@code yWidth × yHeight} bytes
     * @param uData   chroma-U plane, {@code uvWidth × uvHeight} bytes
     * @param vData   chroma-V plane, {@code uvWidth × uvHeight} bytes
     */
    public void uploadFrame(AsyncTextureUploader pbo, byte[] yData, byte[] uData, byte[] vData) {
        if (!initialized) return;

        pbo.uploadR8Plane(yTexId, yData, yWidth, yHeight);
        pbo.uploadR8Plane(uTexId, uData, uvWidth, uvHeight);
        pbo.uploadR8Plane(vTexId, vData, uvWidth, uvHeight);
    }

    public void destroy() {
        if (yTexId > 0) { GL11.glDeleteTextures(yTexId); yTexId = 0; }
        if (uTexId > 0) { GL11.glDeleteTextures(uTexId); uTexId = 0; }
        if (vTexId > 0) { GL11.glDeleteTextures(vTexId); vTexId = 0; }
        initialized = false;
    }
}
