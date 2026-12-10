package org.sawiq.collins.mc.playback;

import java.util.Optional;
import org.sawiq.collins.client.media.MediaDescriptor;
import org.sawiq.collins.client.media.MediaException;
import org.sawiq.collins.client.media.MediaSession;
import org.sawiq.collins.client.sync.PlaybackClock;
import org.sawiq.collins.mc.audio.AudioPump;
import org.sawiq.collins.mc.audio.ScreenAudio;

/**
 * One open native session with its sound and clock.
 *
 * <p>The clock picks which video frame is due. While the media has sound it follows what is audible; until
 * the first samples play it stands still, so the picture never runs ahead of the sound it waits for.
 */
final class MediaPlayback implements AutoCloseable {

    private final MediaSession session;
    private final AudioPump pump;
    private final PlaybackClock clock = new PlaybackClock();
    private ScreenAudio audio;
    private boolean ready;
    private boolean paused;

    private MediaPlayback(MediaSession session, AudioPump pump, long startUs) {
        this.session = session;
        this.pump = pump;
        clock.reset(startUs, System.nanoTime());
    }

    static MediaPlayback open(MediaDescriptor descriptor, AudioPump pump) throws MediaException {
        return new MediaPlayback(MediaSession.open(descriptor), pump, descriptor.startUs());
    }

    MediaSession.State state() {
        return session.state();
    }

    String error() {
        return session.error();
    }

    MediaSession.Info info() {
        return session.info();
    }

    MediaSession.Stats stats() {
        return session.stats();
    }

    /** True once the session has opened; attaches the sound on the first call that sees it open. */
    boolean pollReady() {
        if (ready) {
            return true;
        }
        MediaSession.State state = session.state();
        if (state != MediaSession.State.READY && state != MediaSession.State.ENDED) {
            return false;
        }
        if (session.info().hasAudio()) {
            audio = new ScreenAudio(session);
            audio.setPaused(paused);
            pump.add(audio);
        }
        ready = true;
        return true;
    }

    void seek(long targetUs) {
        session.seek(targetUs);
        if (audio != null) {
            audio.flush();
        }
        clock.reset(targetUs, System.nanoTime());
    }

    void setPaused(boolean pause) {
        if (pause == paused) {
            return;
        }
        paused = pause;
        if (audio != null) {
            audio.setPaused(pause);
        }
    }

    /**
     * Whether playback could start right now without waiting for data: sound queued for media with sound,
     * a decoded picture otherwise.
     */
    boolean isPrimed() {
        if (!ready) {
            return false;
        }
        return audio != null ? audio.isPrimed() : session.stats().queuedFrames() > 0;
    }

    void setRate(double rate) {
        clock.setRate(rate, System.nanoTime());
    }

    /** Media time playing now. */
    long positionUs() {
        long now = System.nanoTime();
        long audible = audio == null ? Long.MIN_VALUE : audio.playbackPtsUs();
        boolean waitingForSound = audio != null && audible == Long.MIN_VALUE;
        clock.setPaused(paused || waitingForSound, now);
        if (audible != Long.MIN_VALUE) {
            clock.follow(audible, now);
        }
        return clock.now(now);
    }

    /** The frame due now when the picture should change. Render thread. */
    Optional<MediaSession.VideoFrame> acquireFrame() {
        return session.acquireFrame(ready ? positionUs() : 0);
    }

    void place(double x, double y, double z, float gain, float radius, float pitch, double occlusion) {
        if (audio != null) {
            audio.place(x, y, z, gain, radius, pitch);
            audio.setOcclusion(occlusion);
        }
    }

    @Override
    public void close() {
        if (audio != null) {
            pump.remove(audio);
            audio.close();
            audio = null;
        }
        session.close();
    }
}
