package org.sawiq.collins.fabric.client.video;

import net.minecraft.client.MinecraftClient;
import net.minecraft.client.texture.NativeImage;
import net.minecraft.client.texture.NativeImageBackedTexture;
import net.minecraft.util.Identifier;
import org.lwjgl.system.MemoryUtil;
import org.sawiq.collins.fabric.mixin.AbstractTextureAccessor;
import org.sawiq.collins.fabric.mixin.NativeImageAccessor;

import java.nio.IntBuffer;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Manages the frame buffering pipeline for a {@link VideoScreen}:
 * texture lifecycle, buffer pool, frame queue, and paced frame upload.
 *
 * <p>Extracted from {@link VideoScreen} to separate frame delivery
 * from playback timing and download state.</p>
 */
public final class FrameBuffer {

    private static final boolean DEBUG = false;
    private static final long UPLOAD_LOG_INTERVAL_NS = 2_000_000_000L;

    static final int BUFFER_POOL_SIZE = 60;
    static final int MIN_BUFFER_FRAMES_VOD = 15;
    static final int MIN_BUFFER_FRAMES_LIVE = 3;
    static final int MAX_BUFFER_FRAMES = 45;

    private record InitReq(int videoW, int videoH, int targetW, int targetH, double fps) {}
    private record FrameData(int[] abgr, int w, int h, long timestampUs) {}

    private final AtomicReference<InitReq> pendingInit = new AtomicReference<>(null);
    private final ConcurrentLinkedQueue<FrameData> frameQueue = new ConcurrentLinkedQueue<>();
    private final AtomicInteger frameQueueSize = new AtomicInteger(0);
    private final AtomicBoolean pendingStop = new AtomicBoolean(false);
    private final ConcurrentLinkedQueue<int[]> freeBuffers = new ConcurrentLinkedQueue<>();

    private volatile boolean buffering = true;
    private double videoFps = 30.0;
    private volatile long playbackStartNs = 0;
    private long framesShown = 0;
    private long lastUploadLogNs = 0;

    // Texture state
    private NativeImageBackedTexture texture;
    private Identifier texId;
    private int texW, texH;
    private long nativePtr = 0;
    private IntBuffer nativeDst = null;
    private final String screenName;

    // Async PBO uploader (render thread only)
    private AsyncTextureUploader pboUploader;

    FrameBuffer(String screenName) {
        this.screenName = screenName;
    }

    // ==================== Texture lifecycle ====================

    boolean hasTexture() { return texture != null && texId != null; }
    Identifier textureId() { return texId; }
    int texW() { return texW; }
    int texH() { return texH; }

    void clearTexture() {
        if (texture != null) {
            try {
                texture.close();
            } catch (Exception ignored) {}
            texture = null;
        }
        if (pboUploader != null) {
            pboUploader.cleanup();
            pboUploader = null;
        }
    }

    // ==================== FrameSink callbacks (decoder thread) ====================

    void initVideo(int videoW, int videoH, int targetW, int targetH, double fps) {
        pendingInit.set(new InitReq(videoW, videoH, targetW, targetH, fps));
    }

    void onFrame(int[] abgr, int w, int h, long timestampUs, boolean renderVideo) {
        if (abgr == null) return;

        if (!renderVideo) {
            freeBuffers.offer(abgr);
            return;
        }

        if (frameQueueSize.get() >= MAX_BUFFER_FRAMES) {
            freeBuffers.offer(abgr);
            return;
        }

        frameQueue.offer(new FrameData(abgr, w, h, timestampUs));
        frameQueueSize.incrementAndGet();
    }

    void onStop() {
        pendingStop.set(true);
    }

    boolean canAcceptFrame() {
        return frameQueueSize.get() < MAX_BUFFER_FRAMES;
    }

    int[] borrowBuffer() {
        return freeBuffers.poll();
    }

    void returnBuffer(int[] buf) {
        if (buf != null) {
            freeBuffers.offer(buf);
        }
    }

    boolean isBufferReady(boolean renderVideo) {
        if (!renderVideo) return true;
        return !buffering;
    }

    // ==================== Pending stop / init (render thread) ====================

    boolean consumePendingStop() {
        return pendingStop.getAndSet(false);
    }

    boolean hasPendingInit() {
        return pendingInit.get() != null;
    }

    /**
     * Applies a pending init request if one exists. Returns true if
     * an init was applied (caller should clear frame-dependent state).
     */
    boolean applyPendingInit() {
        InitReq req = pendingInit.getAndSet(null);
        if (req == null) return false;

        int prevTexW = this.texW;
        int prevTexH = this.texH;
        this.texW = req.targetW();
        this.texH = req.targetH();
        this.videoFps = req.fps();

        if (texId == null) {
            texId = Identifier.of("collins", "screen/" + screenName.toLowerCase());
        }

        boolean sameTextureSize = texture != null && prevTexW == req.targetW() && prevTexH == req.targetH();
        if (!sameTextureSize && texture != null) {
            texture.close();
            texture = null;
        }

        if (texture == null) {
            texture = new NativeImageBackedTexture("collins:" + texId, texW, texH, true);
            MinecraftClient.getInstance().getTextureManager().registerTexture(texId, texture);
        }

        NativeImage imgForPtr = texture.getImage();
        if (imgForPtr != null) {
            nativePtr = ((NativeImageAccessor) (Object) imgForPtr).collins$getPointer();
            nativeDst = MemoryUtil.memIntBuffer(nativePtr, texW * texH);
        } else {
            nativePtr = 0;
            nativeDst = null;
        }

        if (!sameTextureSize) {
            NativeImage img = texture.getImage();
            if (img != null) {
                img.fillRect(0, 0, texW, texH, 0xFF000000);
            }
            texture.upload();
        }

        frameQueue.clear();
        frameQueueSize.set(0);
        buffering = true;
        playbackStartNs = 0;
        framesShown = 0;
        lastUploadLogNs = 0;

        freeBuffers.clear();
        int pixels = texW * texH;
        for (int i = 0; i < BUFFER_POOL_SIZE; i++) {
            freeBuffers.offer(new int[pixels]);
        }

        if (DEBUG) System.out.println("[Collins] initVideo " + texW + "x" + texH + " fps=" + videoFps + " pool=" + BUFFER_POOL_SIZE + " buffering...");
        return true;
    }

    // ==================== Frame upload (render thread) ====================

    /**
     * Paces and uploads a frame from the queue. Returns the timestamp
     * of the displayed frame (in microseconds), or -1 if no frame was
     * displayed.
     */
    long uploadPendingFrame(boolean liveStream) {
        if (texture == null) return -1;

        int queueSize = frameQueueSize.get();

        if (buffering) {
            long now = System.nanoTime();
            if (now - lastUploadLogNs >= UPLOAD_LOG_INTERVAL_NS) {
                lastUploadLogNs = now;
                if (DEBUG) System.out.println("[Collins] buffering... " + queueSize + "/" + requiredBufferFrames(liveStream) + " frames");
            }
            if (queueSize < requiredBufferFrames(liveStream)) {
                return -1;
            }
            buffering = false;
            if (playbackStartNs == 0) playbackStartNs = System.nanoTime();
            framesShown = 0;
            if (DEBUG) System.out.println("[Collins] buffering done, queue=" + queueSize + " frames, fps=" + videoFps);
        }

        if (playbackStartNs == 0) playbackStartNs = System.nanoTime();

        long now = System.nanoTime();
        long elapsedUs = (now - playbackStartNs) / 1000L;

        FrameData frame = frameQueue.peek();
        if (frame == null) return -1;

        FrameData chosen = null;
        while (true) {
            FrameData next = frameQueue.peek();
            if (next == null) break;
            if (next.timestampUs() > elapsedUs) break;

            chosen = frameQueue.poll();
            if (chosen == null) break;
            frameQueueSize.decrementAndGet();

            FrameData peekAfter = frameQueue.peek();
            if (peekAfter != null && peekAfter.timestampUs() <= elapsedUs) {
                freeBuffers.offer(chosen.abgr());
                chosen = null;
            }
        }

        if (chosen == null) return -1;
        frame = chosen;
        framesShown++;

        int w = frame.w();
        int h = frame.h();
        int[] abgr = frame.abgr();

        if (w != texW || h != texH) {
            freeBuffers.offer(abgr);
            return -1;
        }

        // Async PBO upload: avoids GPU pipeline stall from synchronous glTexSubImage2D
        int glId = ((AbstractTextureAccessor) (Object) texture).collins$getGlId();
        if (glId <= 0) {
            // Fallback: synchronous upload via NativeImage
            IntBuffer dst = nativeDst;
            if (dst == null) {
                freeBuffers.offer(abgr);
                return -1;
            }
            int pixels = texW * texH;
            dst.position(0);
            dst.put(abgr, 0, pixels);
            texture.upload();
        } else {
            if (pboUploader == null) {
                pboUploader = new AsyncTextureUploader();
            }
            pboUploader.uploadRgba(glId, abgr, w, h);
        }

        freeBuffers.offer(abgr);

        if (now - lastUploadLogNs >= UPLOAD_LOG_INTERVAL_NS) {
            lastUploadLogNs = now;
            long lagUs = elapsedUs - frame.timestampUs();
            if (DEBUG) System.out.println("[Collins] frame " + framesShown + " ts=" + (frame.timestampUs()/1000) + "ms lag=" + (lagUs/1000) + "ms queue=" + queueSize);
        }

        return frame.timestampUs();
    }

    // ==================== Reset / state ====================

    void reset() {
        frameQueue.clear();
        frameQueueSize.set(0);
        buffering = true;
        playbackStartNs = 0;
        framesShown = 0;
        lastUploadLogNs = 0;
    }

    void setPlaybackStartNs(long ns) {
        this.playbackStartNs = ns;
    }

    long getPlaybackStartNs() {
        return playbackStartNs;
    }

    int getQueueSize() {
        return frameQueueSize.get();
    }

    private int requiredBufferFrames(boolean liveStream) {
        return liveStream ? MIN_BUFFER_FRAMES_LIVE : MIN_BUFFER_FRAMES_VOD;
    }
}
