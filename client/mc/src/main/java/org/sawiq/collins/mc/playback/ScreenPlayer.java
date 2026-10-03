package org.sawiq.collins.mc.playback;

import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import org.sawiq.collins.client.media.MediaDescriptor;
import org.sawiq.collins.client.media.MediaException;
import org.sawiq.collins.client.media.MediaSession;
import org.sawiq.collins.client.resolve.QualityPolicy;
import org.sawiq.collins.client.resolve.ResolvedMedia;
import org.sawiq.collins.client.sync.DriftPolicy;
import org.sawiq.collins.domain.playback.PlaybackMode;
import org.sawiq.collins.domain.playback.Timeline;
import org.sawiq.collins.mc.CollinsClient;
import org.sawiq.collins.mc.audio.ScreenAudio;
import org.sawiq.collins.mc.compat.ScreenTexture;
import org.sawiq.collins.mc.render.ScreenGeometry;
import org.sawiq.collins.protocol.model.ScreenState;

/**
 * Plays one screen: resolves its media, runs a native session while the screen is active, follows the shared
 * timeline and uploads frames into the screen's texture.
 *
 * <p>Ticked on the client thread and rendered on the render thread, which in Minecraft are the same thread.
 */
public final class ScreenPlayer implements AutoCloseable {

    public enum Phase {
        IDLE, RESOLVING, OPENING, PLAYING, FAILED
    }

    /** A failed screen tries again after this long, in case the link or the network recovered. */
    private static final long RETRY_AFTER_FAILURE_MS = 30_000;

    private final PlayerContext context;
    private final ScreenTexture texture = new ScreenTexture();
    private ScreenState screen;
    private ScreenGeometry geometry;
    private Phase phase = Phase.IDLE;
    private String error = "";
    private CompletableFuture<ResolvedMedia> pendingResolve;
    private ResolvedMedia resolved;
    private MediaSession session;
    private ScreenAudio audio;
    private String sessionUrl = "";
    private int seenEpoch;
    private long lastSeekWallMs;
    private long failedAtMs;
    private boolean durationReported;
    private double pitch = 1.0;
    /** Wall-clock anchor for media without audio: media time {@code anchorMediaUs} at local time {@code anchorWallMs}. */
    private long anchorMediaUs;
    private long anchorWallMs;
    private long pausedMediaUs = Long.MIN_VALUE;

    public ScreenPlayer(PlayerContext context, ScreenState screen) {
        this.context = context;
        update(screen);
    }

    public ScreenState screen() {
        return screen;
    }

    public ScreenGeometry geometry() {
        return geometry;
    }

    public Phase phase() {
        return phase;
    }

    public String error() {
        return error;
    }

    public ScreenTexture texture() {
        return texture;
    }

    public Optional<MediaSession.Stats> stats() {
        return session == null ? Optional.empty() : Optional.of(session.stats());
    }

    public Optional<ResolvedMedia> resolved() {
        return Optional.ofNullable(resolved);
    }

    /** New server state for this screen. A different media URL starts over; everything else is followed live. */
    public void update(ScreenState next) {
        boolean mediaChanged = screen == null || !screen.media().url().equals(next.media().url());
        boolean boundsChanged = screen == null || !screen.bounds().equals(next.bounds());
        screen = next;
        if (boundsChanged) {
            geometry = ScreenGeometry.of(next.bounds());
        }
        if (mediaChanged) {
            stopMedia();
            resolved = null;
            pendingResolve = null;
            durationReported = false;
            phase = Phase.IDLE;
            error = "";
        }
    }

    /**
     * @param active    whether this screen may hold a decoder right now (budget, distance)
     * @param pixelsPerBlock how many screen pixels one block of this screen covers on the player's monitor
     */
    public void tick(boolean active, double pixelsPerBlock) {
        if (!screen.media().isPresent()) {
            stopMedia();
            phase = Phase.IDLE;
            return;
        }
        if (!active) {
            stopMedia();
            if (phase == Phase.OPENING || phase == Phase.PLAYING) {
                phase = Phase.IDLE;
            }
            return;
        }
        switch (phase) {
            case IDLE -> startResolve();
            case RESOLVING -> finishResolve(pixelsPerBlock);
            case OPENING -> finishOpen();
            case PLAYING -> follow();
            case FAILED -> {
                if (System.currentTimeMillis() - failedAtMs > RETRY_AFTER_FAILURE_MS) {
                    phase = Phase.IDLE;
                }
            }
        }
    }

    private void startResolve() {
        if (resolved != null) {
            phase = Phase.RESOLVING;
            return;
        }
        pendingResolve = context.resolver().resolve(screen.media().url());
        phase = Phase.RESOLVING;
    }

    private void finishResolve(double pixelsPerBlock) {
        if (resolved == null) {
            if (pendingResolve == null || !pendingResolve.isDone()) {
                return;
            }
            try {
                resolved = pendingResolve.join();
            } catch (CompletionException e) {
                fail(e.getCause() instanceof MediaException m ? m.getMessage() : "Could not resolve the link");
                return;
            }
        }
        int screenPixels = (int) Math.round(pixelsPerBlock * geometry.heightBlocks());
        int target = QualityPolicy.targetHeight(screenPixels,
                minPositive(context.serverMaxHeight(), screen.settings().maxVideoHeight()), context.playerMaxHeight());
        Optional<QualityPolicy.Choice> choice = context.quality().choose(resolved, target, context.language());
        if (choice.isEmpty()) {
            fail("Nothing playable at this link");
            return;
        }
        open(choice.get(), target);
    }

    private void open(QualityPolicy.Choice choice, int targetHeight) {
        ResolvedMedia media = resolved;
        MediaDescriptor.Track video = choice.video() == null ? null
                : new MediaDescriptor.Track(choice.video().url(), media.headers(), choice.video().format());
        MediaDescriptor.Track separateAudio = choice.audio()
                .map(a -> new MediaDescriptor.Track(a.url(), media.headers(), a.format())).orElse(null);
        long startUs = media.live() ? 0 : Math.max(0, targetPositionMs()) * 1000;
        int boxHeight = Math.max(144, targetHeight);
        MediaDescriptor descriptor = new MediaDescriptor(video, separateAudio, startUs, context.hardwareDecode(), true,
                context.network(), new MediaDescriptor.Box(boxHeight * 2, boxHeight));
        try {
            session = MediaSession.open(descriptor);
        } catch (MediaException e) {
            fail(e.getMessage());
            return;
        }
        sessionUrl = screen.media().url();
        seenEpoch = screen.timeline().epoch();
        anchor(startUs);
        phase = Phase.OPENING;
    }

    private void finishOpen() {
        switch (session.state()) {
            case OPENING -> {
            }
            case READY, ENDED -> {
                MediaSession.Info info = session.info();
                if (info.hasAudio()) {
                    audio = new ScreenAudio(session);
                    context.audio().add(audio);
                }
                reportDuration(info);
                phase = Phase.PLAYING;
            }
            case FAILED, CLOSED -> fail(session.error());
        }
    }

    private void follow() {
        if (session.state() == MediaSession.State.FAILED) {
            fail(session.error());
            return;
        }
        Timeline timeline = screen.timeline();
        boolean paused = timeline.paused();
        if (audio != null) {
            audio.setPaused(paused);
        }
        updatePauseAnchor(paused);
        if (resolved != null && resolved.live()) {
            return;
        }
        long target = targetPositionMs();
        if (screen.timeline().epoch() != seenEpoch) {
            seenEpoch = screen.timeline().epoch();
            seek(target);
            return;
        }
        if (paused || screen.mode() == PlaybackMode.LOCAL) {
            pitch = 1.0;
            return;
        }
        long local = currentMediaUs() / 1000;
        if (local < 0) {
            return;
        }
        long sinceSeek = System.currentTimeMillis() - lastSeekWallMs;
        switch (DriftPolicy.decide(local, target, sinceSeek)) {
            case DriftPolicy.None none -> pitch = 1.0;
            case DriftPolicy.Nudge nudge -> pitch = nudge.rate();
            case DriftPolicy.Seek seek -> seek(seek.targetMs());
        }
    }

    private void seek(long targetMs) {
        long targetUs = Math.max(0, targetMs) * 1000;
        session.seek(targetUs);
        if (audio != null) {
            audio.flush();
        }
        anchor(targetUs);
        lastSeekWallMs = System.currentTimeMillis();
        pitch = 1.0;
    }

    private void anchor(long mediaUs) {
        anchorMediaUs = mediaUs;
        anchorWallMs = System.currentTimeMillis();
        pausedMediaUs = Long.MIN_VALUE;
    }

    private void updatePauseAnchor(boolean paused) {
        if (paused && pausedMediaUs == Long.MIN_VALUE) {
            pausedMediaUs = Math.max(0, currentMediaUs());
        } else if (!paused && pausedMediaUs != Long.MIN_VALUE) {
            anchor(pausedMediaUs);
        }
    }

    /** Where playback is: the audible audio position, or a wall clock for silent media. */
    public long currentMediaUs() {
        if (pausedMediaUs != Long.MIN_VALUE) {
            return pausedMediaUs;
        }
        if (audio != null) {
            long audible = audio.playbackPtsUs();
            if (audible != Long.MIN_VALUE) {
                return audible;
            }
            return anchorMediaUs;
        }
        return anchorMediaUs + (System.currentTimeMillis() - anchorWallMs) * 1000;
    }

    private long targetPositionMs() {
        return screen.timeline().positionAt(context.nowMs(screen));
    }

    private void reportDuration(MediaSession.Info info) {
        if (!durationReported && info.durationUs() > 0 && !screen.timeline().hasKnownDuration() && !resolved.live()) {
            context.reportDuration(screen.id(), sessionUrl, info.durationUs() / 1000);
            durationReported = true;
        }
    }

    /** Uploads the frame due now, if it changed. Render thread. */
    public void uploadFrame() {
        if (session == null || (phase != Phase.PLAYING && phase != Phase.OPENING)) {
            return;
        }
        long target = phase == Phase.PLAYING ? currentMediaUs() : 0;
        session.acquireFrame(target).ifPresent(texture::upload);
    }

    /** Places this screen's sound for the listener; called every client tick while playing. */
    public void placeAudio(double listenerX, double listenerY, double listenerZ) {
        if (audio == null) {
            return;
        }
        double[] at = geometry.closestPoint(listenerX, listenerY, listenerZ);
        float gain = screen.settings().volume() * context.volume();
        audio.place(at[0], at[1], at[2], gain, screen.settings().hearRadius(), (float) pitch);
    }

    private void fail(String message) {
        stopMedia();
        error = message == null || message.isBlank() ? "Playback failed" : message;
        CollinsClient.LOG.warn("Screen \"{}\" cannot play: {}", screen.name(), error);
        phase = Phase.FAILED;
        failedAtMs = System.currentTimeMillis();
        context.resolver().invalidate(screen.media().url());
        resolved = null;
    }

    private void stopMedia() {
        if (audio != null) {
            context.audio().remove(audio);
            audio.close();
            audio = null;
        }
        if (session != null) {
            session.close();
            session = null;
        }
        pitch = 1.0;
    }

    private static int minPositive(int a, int b) {
        if (a <= 0) {
            return b;
        }
        return b <= 0 ? a : Math.min(a, b);
    }

    @Override
    public void close() {
        stopMedia();
        texture.close();
    }
}
