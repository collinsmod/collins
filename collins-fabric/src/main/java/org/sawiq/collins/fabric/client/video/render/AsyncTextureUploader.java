package org.sawiq.collins.fabric.client.video.render;

import com.mojang.blaze3d.opengl.GlStateManager;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL21;
import org.lwjgl.opengl.GL30;
import org.lwjgl.system.MemoryUtil;

import java.nio.ByteBuffer;
import java.nio.IntBuffer;

import java.nio.ByteOrder;

/**
 * Async, low-stall texture uploader based on a ring buffer of Pixel Buffer Objects.
 *
 * <p>Adapted from Dream Displays' {@code AsyncTextureUploader} (Kotlin) to Java.
 * The ring of {@value #PBO_COUNT} PBOs ensures the GPU has finished reading from
 * each buffer by the time the CPU reuses it, eliminating the pipeline stall that
 * a synchronous {@code glTexSubImage2D} from system memory causes every frame.</p>
 *
 * <p>All methods <strong>must</strong> be called on the render thread (the OpenGL
 * context is current there).</p>
 */
public final class AsyncTextureUploader {

    private static final int PBO_COUNT = 3;

    private final int[] pboIds = new int[PBO_COUNT];
    private final int[] pboCapacities = new int[PBO_COUNT];
    private int ringIndex = 0;

    private boolean initialized = false;

    public AsyncTextureUploader() {
        // PBO IDs are created lazily on first upload to guarantee we're on the render thread.
    }

    private void initGl() {
        for (int i = 0; i < PBO_COUNT; i++) {
            pboIds[i] = GL15.glGenBuffers();
        }
        initialized = true;
    }

    /**
     * Uploads {@code pixels} ints (RGBA/ABGR, 4 bytes each) from {@code src} into
     * the OpenGL texture {@code texId} at mipmap level 0, using the next PBO in the ring.
     *
     * @param texId  OpenGL texture ID (from {@code AbstractTexture.getGlId()})
     * @param src    IntBuffer containing the pixel data (position 0, {@code pixels} ints remaining)
     * @param w      texture width in pixels
     * @param h      texture height in pixels
     */
    public void uploadRgba(int texId, int[] src, int w, int h) {
        if (!initialized) initGl();

        int pixels = w * h;
        int size = pixels * 4; // bytes
        if (size <= 0 || src.length < pixels) return;

        int slot = ringIndex;
        int pbo = pboIds[ringIndex];
        ringIndex = (ringIndex + 1) % PBO_COUNT;

        GlStateManager._glBindBuffer(GL21.GL_PIXEL_UNPACK_BUFFER, pbo);

        if (size > pboCapacities[slot]) {
            GL15.glBufferData(GL21.GL_PIXEL_UNPACK_BUFFER, (long) size, GL15.GL_STREAM_DRAW);
            pboCapacities[slot] = size;
        }

        // Map the PBO and copy pixel data from heap array into it
        ByteBuffer mapped = GL30.glMapBufferRange(
                GL21.GL_PIXEL_UNPACK_BUFFER,
                0L,
                (long) size,
                GL30.GL_MAP_WRITE_BIT | GL30.GL_MAP_INVALIDATE_BUFFER_BIT | GL30.GL_MAP_UNSYNCHRONIZED_BIT
        );

        if (mapped != null) {
            mapped.limit(size);
            mapped.asIntBuffer().put(src, 0, pixels);
            GL30.glUnmapBuffer(GL21.GL_PIXEL_UNPACK_BUFFER);
        } else {
            // Fallback: glBufferSubData with a heap-backed ByteBuffer
            ByteBuffer view = ByteBuffer.allocate(size).order(java.nio.ByteOrder.LITTLE_ENDIAN);
            view.asIntBuffer().put(src, 0, pixels);
            GL15.glBufferSubData(GL21.GL_PIXEL_UNPACK_BUFFER, 0L, view);
        }

        // Async GPU copy: PBO → texture (offset 0 = read from PBO, not RAM)
        GlStateManager._bindTexture(texId);
        GlStateManager._pixelStore(GL11.GL_UNPACK_ALIGNMENT, 4);
        GlStateManager._pixelStore(GL11.GL_UNPACK_ROW_LENGTH, 0);
        GlStateManager._pixelStore(GL11.GL_UNPACK_SKIP_ROWS, 0);
        GlStateManager._pixelStore(GL11.GL_UNPACK_SKIP_PIXELS, 0);

        GlStateManager._texSubImage2D(
                GL11.GL_TEXTURE_2D, 0, 0, 0, w, h,
                GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, 0L
        );

        GlStateManager._glBindBuffer(GL21.GL_PIXEL_UNPACK_BUFFER, 0);
    }

    /**
     * Uploads a single R8 plane (for YUV I420: Y at full res, U/V at half res).
     *
     * @param texId  OpenGL texture ID for this plane
     * @param src    ByteBuffer containing the plane data
     * @param w      plane width
     * @param h      plane height
     */
    public void uploadR8Plane(int texId, ByteBuffer src, int w, int h) {
        if (!initialized) initGl();

        int size = w * h; // 1 byte per pixel for R8
        if (size <= 0 || src.remaining() < size) return;

        int slot = ringIndex;
        int pbo = pboIds[ringIndex];
        ringIndex = (ringIndex + 1) % PBO_COUNT;

        GlStateManager._glBindBuffer(GL21.GL_PIXEL_UNPACK_BUFFER, pbo);

        if (size > pboCapacities[slot]) {
            GL15.glBufferData(GL21.GL_PIXEL_UNPACK_BUFFER, (long) size, GL15.GL_STREAM_DRAW);
            pboCapacities[slot] = size;
        }

        ByteBuffer mapped = GL30.glMapBufferRange(
                GL21.GL_PIXEL_UNPACK_BUFFER,
                0L,
                (long) size,
                GL30.GL_MAP_WRITE_BIT | GL30.GL_MAP_INVALIDATE_BUFFER_BIT | GL30.GL_MAP_UNSYNCHRONIZED_BIT
        );

        if (mapped != null) {
            mapped.limit(size);
            long srcAddr = MemoryUtil.memAddress(src);
            long dstAddr = MemoryUtil.memAddress(mapped);
            MemoryUtil.memCopy(srcAddr, dstAddr, size);
            GL30.glUnmapBuffer(GL21.GL_PIXEL_UNPACK_BUFFER);
        } else {
            GL15.glBufferSubData(GL21.GL_PIXEL_UNPACK_BUFFER, 0L, src);
        }

        GlStateManager._bindTexture(texId);
        GlStateManager._pixelStore(GL11.GL_UNPACK_ALIGNMENT, 1);
        GlStateManager._pixelStore(GL11.GL_UNPACK_ROW_LENGTH, 0);
        GlStateManager._pixelStore(GL11.GL_UNPACK_SKIP_ROWS, 0);
        GlStateManager._pixelStore(GL11.GL_UNPACK_SKIP_PIXELS, 0);

        GlStateManager._texSubImage2D(
                GL11.GL_TEXTURE_2D, 0, 0, 0, w, h,
                GL11.GL_RED, GL11.GL_UNSIGNED_BYTE, 0L
        );

        GlStateManager._pixelStore(GL11.GL_UNPACK_ALIGNMENT, 4);
        GlStateManager._glBindBuffer(GL21.GL_PIXEL_UNPACK_BUFFER, 0);
    }

    /**
     * Overload that accepts a heap byte array — wraps it into a direct ByteBuffer
     * for the PBO copy. Used for YUV plane uploads from the decoder.
     */
    public void uploadR8Plane(int texId, byte[] src, int w, int h) {
        if (!initialized) initGl();

        int size = w * h;
        if (size <= 0 || src.length < size) return;

        int slot = ringIndex;
        int pbo = pboIds[ringIndex];
        ringIndex = (ringIndex + 1) % PBO_COUNT;

        GlStateManager._glBindBuffer(GL21.GL_PIXEL_UNPACK_BUFFER, pbo);

        if (size > pboCapacities[slot]) {
            GL15.glBufferData(GL21.GL_PIXEL_UNPACK_BUFFER, (long) size, GL15.GL_STREAM_DRAW);
            pboCapacities[slot] = size;
        }

        ByteBuffer mapped = GL30.glMapBufferRange(
                GL21.GL_PIXEL_UNPACK_BUFFER,
                0L,
                (long) size,
                GL30.GL_MAP_WRITE_BIT | GL30.GL_MAP_INVALIDATE_BUFFER_BIT | GL30.GL_MAP_UNSYNCHRONIZED_BIT
        );

        if (mapped != null) {
            mapped.limit(size);
            mapped.put(src, 0, size);
            mapped.flip();
            GL30.glUnmapBuffer(GL21.GL_PIXEL_UNPACK_BUFFER);
        } else {
            ByteBuffer view = ByteBuffer.allocateDirect(size).order(ByteOrder.nativeOrder());
            view.put(src, 0, size);
            view.flip();
            GL15.glBufferSubData(GL21.GL_PIXEL_UNPACK_BUFFER, 0L, view);
        }

        GlStateManager._bindTexture(texId);
        GlStateManager._pixelStore(GL11.GL_UNPACK_ALIGNMENT, 1);
        GlStateManager._pixelStore(GL11.GL_UNPACK_ROW_LENGTH, 0);
        GlStateManager._pixelStore(GL11.GL_UNPACK_SKIP_ROWS, 0);
        GlStateManager._pixelStore(GL11.GL_UNPACK_SKIP_PIXELS, 0);

        GlStateManager._texSubImage2D(
                GL11.GL_TEXTURE_2D, 0, 0, 0, w, h,
                GL11.GL_RED, GL11.GL_UNSIGNED_BYTE, 0L
        );

        GlStateManager._pixelStore(GL11.GL_UNPACK_ALIGNMENT, 4);
        GlStateManager._glBindBuffer(GL21.GL_PIXEL_UNPACK_BUFFER, 0);
    }

    /**
     * Releases all PBO buffer IDs. Must be called on the render thread.
     */
    public void cleanup() {
        if (!initialized) return;
        for (int id : pboIds) {
            if (id != 0) GL15.glDeleteBuffers(id);
        }
        java.util.Arrays.fill(pboCapacities, 0);
        ringIndex = 0;
        initialized = false;
    }
}
