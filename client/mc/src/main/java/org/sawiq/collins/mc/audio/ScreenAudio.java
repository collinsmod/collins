package org.sawiq.collins.mc.audio;

import java.util.ArrayDeque;
import java.util.Deque;
import org.lwjgl.openal.AL10;
import org.lwjgl.openal.AL11;
import org.lwjgl.openal.ALC10;
import org.lwjgl.openal.EXTEfx;
import org.lwjgl.system.MemoryUtil;
import org.sawiq.collins.client.media.MediaSession;

/**
 * Streams one session's PCM into an OpenAL source of Minecraft's own audio context.
 *
 * <p>Four 50 ms buffers keep latency around 200 ms while surviving frame-time spikes. The playback position of
 * the source is the master clock of the screen: {@link #playbackPtsUs()} is what is audible right now.
 *
 * <p>{@link #pump()} runs on the audio thread; the setters and {@link #playbackPtsUs()} may be called from the
 * render thread. OpenAL Soft is thread-safe; the bookkeeping here is guarded by {@code this}.
 */
public final class ScreenAudio implements AutoCloseable {

    private static final int BUFFER_COUNT = 4;
    private static final int FRAMES_PER_BUFFER = MediaSession.AUDIO_RATE / 20;
    private static final int AL_DISTANCE_MODEL = 0xD000;
    private static final int AL_LINEAR_DISTANCE = 0xD003;

    private record Queued(int buffer, long ptsUs, int frames) {
    }

    private final MediaSession session;
    private final int channels;
    private final int format;
    private final int source;
    private final Deque<Integer> free = new ArrayDeque<>();
    private final Deque<Queued> queued = new ArrayDeque<>();
    private final long scratch;
    /** EFX low-pass on the direct path for occlusion, 0 where the device has no EFX. */
    private final int filter;
    private boolean paused;
    private boolean closed;

    public ScreenAudio(MediaSession session) {
        this.session = session;
        this.channels = session.channels();
        this.format = channels == 1 ? AL10.AL_FORMAT_MONO16 : AL10.AL_FORMAT_STEREO16;
        this.source = AL10.alGenSources();
        for (int i = 0; i < BUFFER_COUNT; i++) {
            free.add(AL10.alGenBuffers());
        }
        this.scratch = MemoryUtil.nmemAlloc((long) FRAMES_PER_BUFFER * channels * Short.BYTES);
        AL10.alSourcei(source, AL10.AL_SOURCE_RELATIVE, AL10.AL_FALSE);
        AL10.alSourcei(source, AL_DISTANCE_MODEL, AL_LINEAR_DISTANCE);
        AL10.alSourcef(source, AL10.AL_REFERENCE_DISTANCE, 0f);
        AL10.alSourcef(source, AL10.AL_ROLLOFF_FACTOR, 1f);
        this.filter = createLowPass();
        if (filter != 0) {
            AL10.alSourcei(source, EXTEfx.AL_DIRECT_FILTER, filter);
        }
    }

    private static int createLowPass() {
        long device = ALC10.alcGetContextsDevice(ALC10.alcGetCurrentContext());
        if (device == 0 || !ALC10.alcIsExtensionPresent(device, "ALC_EXT_EFX")) {
            return 0;
        }
        int filter = EXTEfx.alGenFilters();
        EXTEfx.alFilteri(filter, EXTEfx.AL_FILTER_TYPE, EXTEfx.AL_FILTER_LOWPASS);
        EXTEfx.alFilterf(filter, EXTEfx.AL_LOWPASS_GAIN, 1f);
        EXTEfx.alFilterf(filter, EXTEfx.AL_LOWPASS_GAINHF, 1f);
        return AL10.alGetError() == AL10.AL_NO_ERROR ? filter : 0;
    }

    /**
     * Muffles the sound by how much of the way is blocked (0 clear, 1 behind thick walls): mostly the highs go,
     * as they do through a real wall, and the level drops a little.
     */
    public synchronized void setOcclusion(double occlusion) {
        if (closed || filter == 0) {
            return;
        }
        float amount = (float) Math.clamp(occlusion, 0, 1);
        EXTEfx.alFilterf(filter, EXTEfx.AL_LOWPASS_GAIN, 1f - 0.45f * amount);
        EXTEfx.alFilterf(filter, EXTEfx.AL_LOWPASS_GAINHF, 1f - 0.92f * amount);
        AL10.alSourcei(source, EXTEfx.AL_DIRECT_FILTER, filter);
    }

    /** Refills processed buffers and keeps the source playing. Audio thread. */
    public synchronized void pump() {
        if (closed) {
            return;
        }
        int processed = AL10.alGetSourcei(source, AL10.AL_BUFFERS_PROCESSED);
        for (int i = 0; i < processed; i++) {
            int buffer = AL10.alSourceUnqueueBuffers(source);
            queued.pollFirst();
            free.addLast(buffer);
        }
        if (paused) {
            return;
        }
        while (!free.isEmpty()) {
            int frames = session.readAudio(scratch, FRAMES_PER_BUFFER);
            if (frames <= 0) {
                break;
            }
            int buffer = free.pollFirst();
            AL10.nalBufferData(buffer, format, scratch, frames * channels * Short.BYTES, MediaSession.AUDIO_RATE);
            AL10.alSourceQueueBuffers(source, buffer);
            queued.addLast(new Queued(buffer, session.lastAudioPtsUs(), frames));
        }
        int state = AL10.alGetSourcei(source, AL10.AL_SOURCE_STATE);
        if (state != AL10.AL_PLAYING && queued.size() >= 2) {
            AL10.alSourcePlay(source);
        }
    }

    /** Media time currently audible, or {@link Long#MIN_VALUE} when nothing is queued. */
    public synchronized long playbackPtsUs() {
        Queued head = queued.peekFirst();
        if (closed || head == null || head.ptsUs() == Long.MIN_VALUE) {
            return Long.MIN_VALUE;
        }
        int offset = AL10.alGetSourcei(source, AL11.AL_SAMPLE_OFFSET);
        return head.ptsUs() + (long) Math.min(offset, head.frames()) * 1_000_000L / MediaSession.AUDIO_RATE;
    }

    public synchronized boolean isStarved() {
        return !paused && queued.isEmpty();
    }

    public synchronized void setPaused(boolean pause) {
        if (closed || pause == paused) {
            return;
        }
        paused = pause;
        if (pause) {
            AL10.alSourcePause(source);
        } else if (!queued.isEmpty()) {
            AL10.alSourcePlay(source);
        }
    }

    /** Drops everything queued, for example after a seek. */
    public synchronized void flush() {
        if (closed) {
            return;
        }
        AL10.alSourceStop(source);
        int processed = AL10.alGetSourcei(source, AL10.AL_BUFFERS_PROCESSED);
        for (int i = 0; i < processed; i++) {
            free.addLast(AL10.alSourceUnqueueBuffers(source));
        }
        queued.clear();
    }

    /**
     * @param gain   0+ (player volume × screen volume)
     * @param radius blocks at which the sound has faded out completely
     */
    public synchronized void place(double x, double y, double z, float gain, float radius, float pitch) {
        if (closed) {
            return;
        }
        AL10.alSource3f(source, AL10.AL_POSITION, (float) x, (float) y, (float) z);
        AL10.alSourcef(source, AL10.AL_GAIN, Math.max(0f, gain));
        AL10.alSourcef(source, AL10.AL_MAX_DISTANCE, Math.max(1f, radius));
        AL10.alSourcef(source, AL10.AL_PITCH, pitch);
    }

    @Override
    public synchronized void close() {
        if (closed) {
            return;
        }
        closed = true;
        AL10.alSourceStop(source);
        AL10.alSourcei(source, AL10.AL_BUFFER, 0);
        AL10.alDeleteSources(source);
        if (filter != 0) {
            EXTEfx.alDeleteFilters(filter);
        }
        for (int buffer : free) {
            AL10.alDeleteBuffers(buffer);
        }
        for (Queued q : queued) {
            AL10.alDeleteBuffers(q.buffer());
        }
        free.clear();
        queued.clear();
        MemoryUtil.nmemFree(scratch);
    }
}
