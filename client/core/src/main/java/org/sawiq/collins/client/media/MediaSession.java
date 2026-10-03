package org.sawiq.collins.client.media;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.Optional;
import org.lwjgl.system.MemoryUtil;

/**
 * One native playback session.
 *
 * <p>Threading: {@link #acquireFrame}, {@link #seek} and {@link #close} must run on the render thread, because
 * a frame's plane memory stays valid only until one of them runs again. {@link #readAudio} runs on the audio
 * thread. {@link #kill()} is safe anywhere.
 */
public final class MediaSession implements AutoCloseable {

    public static final int AUDIO_RATE = 48_000;
    private static final int ERROR_CAPACITY = 512;

    public enum State {
        OPENING, READY, ENDED, FAILED, CLOSED
    }

    public record Info(long durationUs, double frameRate, int width, int height, boolean hasVideo, boolean hasAudio,
                       boolean seekable, boolean hardware) {
    }

    public record Stats(long framesDecoded, long framesDropped, int queuedFrames, int queuedPackets, long bufferedAudioMs) {
    }

    public enum PixelFormat {
        /** Three planes: Y, U, V. */
        I420,
        /** Two planes: Y, interleaved UV. */
        NV12,
        /** One plane of R, G, B, A bytes. */
        RGBA
    }

    /** A decoded picture. Plane addresses point into native memory valid until the next acquire, seek or close. */
    public record VideoFrame(long ptsUs, PixelFormat format, int width, int height, boolean fullRange, boolean bt709,
                             long[] planes, int[] strides) {
    }

    private final long handle;
    private final boolean mono;
    private final long frameInfo = MemoryUtil.nmemAlloc(NativeMedia.FRAME_INFO_BYTES);
    private final long scratch = MemoryUtil.nmemAlloc(Math.max(NativeMedia.MEDIA_INFO_BYTES, NativeMedia.STATS_BYTES));
    private final long audioPts = MemoryUtil.nmemAlloc(Long.BYTES);
    private volatile boolean closed;
    private volatile long lastAudioPtsUs = Long.MIN_VALUE;

    private MediaSession(long handle, boolean mono) {
        this.handle = handle;
        this.mono = mono;
    }

    /** Starts opening in the background; poll {@link #state()}. */
    public static MediaSession open(MediaDescriptor descriptor) throws MediaException {
        if (!NativeLibrary.status().loaded()) {
            throw new MediaException("Native media engine unavailable: " + NativeLibrary.status().reason());
        }
        ByteBuffer json = MemoryUtil.memUTF8(descriptor.toJson(), false);
        long error = MemoryUtil.nmemCalloc(1, ERROR_CAPACITY);
        try {
            long handle = NativeMedia.open(MemoryUtil.memAddress(json), json.remaining(), error, ERROR_CAPACITY);
            if (handle == 0) {
                throw new MediaException(readText(error, ERROR_CAPACITY));
            }
            return new MediaSession(handle, descriptor.mono());
        } finally {
            MemoryUtil.memFree(json);
            MemoryUtil.nmemFree(error);
        }
    }

    static String libavVersion() {
        long buffer = MemoryUtil.nmemAlloc(128);
        try {
            int length = NativeMedia.libavVersion(buffer, 128);
            return MemoryUtil.memUTF8(buffer, length);
        } finally {
            MemoryUtil.nmemFree(buffer);
        }
    }

    public State state() {
        if (closed) {
            return State.CLOSED;
        }
        return switch (NativeMedia.state(handle)) {
            case 0 -> State.OPENING;
            case 1 -> State.READY;
            case 2 -> State.ENDED;
            case 3 -> State.FAILED;
            default -> State.CLOSED;
        };
    }

    public String error() {
        if (closed) {
            return "closed";
        }
        long buffer = MemoryUtil.nmemAlloc(ERROR_CAPACITY);
        try {
            return MemoryUtil.memUTF8(buffer, NativeMedia.error(handle, buffer, ERROR_CAPACITY));
        } finally {
            MemoryUtil.nmemFree(buffer);
        }
    }

    public synchronized Info info() {
        if (closed || NativeMedia.info(handle, scratch) != 0) {
            return new Info(0, 0, 0, 0, false, false, false, false);
        }
        return new Info(MemoryUtil.memGetLong(scratch), MemoryUtil.memGetDouble(scratch + 8),
                MemoryUtil.memGetInt(scratch + 16), MemoryUtil.memGetInt(scratch + 20),
                MemoryUtil.memGetInt(scratch + 24) != 0, MemoryUtil.memGetInt(scratch + 28) != 0,
                MemoryUtil.memGetInt(scratch + 32) != 0, MemoryUtil.memGetInt(scratch + 36) != 0);
    }

    public synchronized Stats stats() {
        if (closed || NativeMedia.stats(handle, scratch) != 0) {
            return new Stats(0, 0, 0, 0, 0);
        }
        return new Stats(MemoryUtil.memGetLong(scratch), MemoryUtil.memGetLong(scratch + 8),
                MemoryUtil.memGetInt(scratch + 16), MemoryUtil.memGetInt(scratch + 20), MemoryUtil.memGetLong(scratch + 24));
    }

    /** The frame due at {@code targetUs} when the picture should change; empty to keep the current one. */
    public Optional<VideoFrame> acquireFrame(long targetUs) {
        if (closed || NativeMedia.acquireFrame(handle, targetUs, frameInfo) != 1) {
            return Optional.empty();
        }
        long base = frameInfo;
        PixelFormat format = switch (MemoryUtil.memGetInt(base + 8)) {
            case 2 -> PixelFormat.NV12;
            case 3 -> PixelFormat.RGBA;
            default -> PixelFormat.I420;
        };
        long[] planes = {MemoryUtil.memGetLong(base + 32), MemoryUtil.memGetLong(base + 40), MemoryUtil.memGetLong(base + 48)};
        int[] strides = {MemoryUtil.memGetInt(base + 56), MemoryUtil.memGetInt(base + 60), MemoryUtil.memGetInt(base + 64)};
        return Optional.of(new VideoFrame(MemoryUtil.memGetLong(base), format, MemoryUtil.memGetInt(base + 12),
                MemoryUtil.memGetInt(base + 16), MemoryUtil.memGetInt(base + 20) != 0, MemoryUtil.memGetInt(base + 24) != 0,
                planes, strides));
    }

    /**
     * Copies up to {@code maxFrames} interleaved 16-bit frames to {@code dst}. After a non-zero result
     * {@link #lastAudioPtsUs()} holds the timestamp of the first copied frame.
     */
    public int readAudio(long dst, int maxFrames) {
        if (closed) {
            return 0;
        }
        int frames = NativeMedia.readAudio(handle, dst, maxFrames, audioPts);
        if (frames > 0) {
            lastAudioPtsUs = MemoryUtil.memGetLong(audioPts);
        }
        return Math.max(0, frames);
    }

    public long lastAudioPtsUs() {
        return lastAudioPtsUs;
    }

    public int channels() {
        return mono ? 1 : 2;
    }

    public void seek(long targetUs) {
        if (!closed) {
            NativeMedia.seek(handle, targetUs);
        }
    }

    /** Stops network and decoding immediately; the handle stays valid until {@link #close()}. */
    public void kill() {
        if (!closed) {
            NativeMedia.kill(handle);
        }
    }

    @Override
    public synchronized void close() {
        if (closed) {
            return;
        }
        closed = true;
        NativeMedia.close(handle);
        MemoryUtil.nmemFree(frameInfo);
        MemoryUtil.nmemFree(scratch);
        MemoryUtil.nmemFree(audioPts);
    }

    private static String readText(long address, int length) {
        byte[] bytes = new byte[length];
        MemoryUtil.memByteBuffer(address, length).get(bytes);
        int end = 0;
        while (end < bytes.length && bytes[end] != 0) {
            end++;
        }
        return new String(bytes, 0, end, StandardCharsets.UTF_8);
    }
}
