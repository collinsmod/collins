package org.sawiq.collins.mc.playback;

import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import org.sawiq.collins.client.media.MediaDescriptor;
import org.sawiq.collins.client.media.MediaException;
import org.sawiq.collins.client.media.MediaSession;
import org.sawiq.collins.client.resolve.PlaybackProblem;
import org.sawiq.collins.client.resolve.QualityPolicy;
import org.sawiq.collins.client.resolve.ResolvedMedia;
import org.sawiq.collins.client.sync.DriftPolicy;
import org.sawiq.collins.domain.playback.PlaybackMode;
import org.sawiq.collins.domain.playback.Timeline;
import org.sawiq.collins.mc.CollinsClient;
import org.sawiq.collins.mc.compat.ScreenTexture;
import org.sawiq.collins.mc.render.ScreenGeometry;
import org.sawiq.collins.protocol.model.ScreenState;

/**
 * Plays one screen: resolves its media, runs a native session while the screen is wanted, follows the shared
 * timeline and uploads frames into the screen's texture.
 *
 * <p>Ticked on the client thread and rendered on the render thread, which in Minecraft are the same thread.
 */
public final class ScreenPlayer implements AutoCloseable {

    public enum Phase {
        IDLE, RESOLVING, OPENING, PLAYING, FAILED
    }

    /** What the manager allows this screen to hold right now. */
    public enum Activity {
        /** Decode and play. */
        ACTIVE,
        /** Out of focus: keep the session paused for a while so coming back is instant. */
        WARM,
        /** Release everything. */
        OFF
    }

    /** A failed screen tries again after this long, in case the link or the network recovered. */
    private static final long RETRY_AFTER_FAILURE_MS = 30_000;
    /** How long a parked session is kept before it is closed. */
    private static final long WARM_KEEP_MS = 15_000;
    private static final int OCCLUSION_EVERY_TICKS = 4;

    private final PlayerContext context;
    private final ScreenTexture texture = new ScreenTexture();
    private ScreenState screen;
    private ScreenGeometry geometry;
    private Phase phase = Phase.IDLE;
    private String error = "";
    private PlaybackProblem problem = PlaybackProblem.OTHER;
    private String failedPlatform = "";
    private CompletableFuture<ResolvedMedia> pendingResolve;
    private ResolvedMedia resolved;
    private MediaPlayback playback;
    private String sessionUrl = "";
    private int videoHeight;
    private int seenEpoch;
    private long lastSeekWallMs;
    private long failedAtMs;
    private long parkedAtMs;
    private boolean durationReported;
    private boolean fullscreen;
    private double pitch = 1.0;
    private double occlusion;
    private int occlusionTicks;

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

    /** What kind of failure {@link #error()} is, for advice in the UI. */
    public PlaybackProblem problem() {
        return problem;
    }

    /** Platform of the link that failed, for example {@code youtube}; empty when unknown. */
    public String failedPlatform() {
        return failedPlatform;
    }

    public ScreenTexture texture() {
        return texture;
    }

    public Optional<MediaSession.Stats> stats() {
        return playback == null ? Optional.empty() : Optional.of(playback.stats());
    }

    public Optional<ResolvedMedia> resolved() {
        return Optional.ofNullable(resolved);
    }

    /** Height of the video track being played, 0 when none is open. */
    public int videoHeight() {
        return playback == null ? 0 : videoHeight;
    }

    /** While shown fullscreen the screen keeps playing wherever the player is, and its sound follows them. */
    public void setFullscreen(boolean value) {
        fullscreen = value;
    }

    public boolean isFullscreen() {
        return fullscreen;
    }

    /** True while the screen waits for the network: resolving, opening or refilling after a seek. */
    public boolean isLoading() {
        return phase == Phase.RESOLVING || phase == Phase.OPENING;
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
            // The old video's last picture would otherwise stay up while the new one loads.
            texture.close();
            resolved = null;
            pendingResolve = null;
            durationReported = false;
            phase = Phase.IDLE;
            error = "";
        }
    }

    /**
     * @param activity       what this screen may hold right now
     * @param pixelsPerBlock how many screen pixels one block of this screen covers on the player's monitor
     */
    public void tick(Activity activity, double pixelsPerBlock) {
        if (!screen.media().isPresent()) {
            stopMedia();
            texture.close();
            phase = Phase.IDLE;
            return;
        }
        if (activity != Activity.ACTIVE) {
            park(activity);
            return;
        }
        parkedAtMs = 0;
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

    /** Pauses a playing session so it can resume at once, and closes it when kept too long or not allowed. */
    private void park(Activity activity) {
        boolean keep = activity == Activity.WARM && phase == Phase.PLAYING && playback != null;
        if (keep && parkedAtMs == 0) {
            parkedAtMs = System.currentTimeMillis();
        }
        if (keep && System.currentTimeMillis() - parkedAtMs < WARM_KEEP_MS) {
            playback.setPaused(true);
            return;
        }
        stopMedia();
        parkedAtMs = 0;
        if (phase == Phase.OPENING || phase == Phase.PLAYING) {
            phase = Phase.IDLE;
        }
    }

    private void startResolve() {
        if (resolved == null) {
            pendingResolve = context.resolver().resolve(screen.media().url());
        }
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
            playback = MediaPlayback.open(descriptor, context.audio());
        } catch (MediaException e) {
            fail(e.getMessage());
            return;
        }
        sessionUrl = screen.media().url();
        videoHeight = choice.video() == null ? 0 : choice.video().height();
        seenEpoch = screen.timeline().epoch();
        lastSeekWallMs = System.currentTimeMillis();
        phase = Phase.OPENING;
    }

    private void finishOpen() {
        MediaSession.State state = playback.state();
        if (state == MediaSession.State.FAILED || state == MediaSession.State.CLOSED) {
            fail(playback.error());
            return;
        }
        if (playback.pollReady()) {
            reportDuration(playback.info());
            phase = Phase.PLAYING;
            follow();
        }
    }

    private void follow() {
        if (playback.state() == MediaSession.State.FAILED) {
            fail(playback.error());
            return;
        }
        Timeline timeline = screen.timeline();
        playback.setPaused(timeline.paused());
        if (resolved != null && resolved.live()) {
            return;
        }
        long target = targetPositionMs();
        if (timeline.epoch() != seenEpoch) {
            seenEpoch = timeline.epoch();
            seek(target);
            return;
        }
        if (timeline.paused() || screen.mode() == PlaybackMode.LOCAL) {
            setPitch(1.0);
            return;
        }
        long local = playback.positionUs() / 1000;
        long sinceSeek = System.currentTimeMillis() - lastSeekWallMs;
        switch (DriftPolicy.decide(local, target, sinceSeek)) {
            case DriftPolicy.None none -> setPitch(1.0);
            case DriftPolicy.Nudge nudge -> setPitch(nudge.rate());
            case DriftPolicy.Seek seek -> seek(seek.targetMs());
        }
    }

    private void seek(long targetMs) {
        playback.seek(Math.max(0, targetMs) * 1000);
        lastSeekWallMs = System.currentTimeMillis();
        setPitch(1.0);
    }

    private void setPitch(double rate) {
        pitch = rate;
        playback.setRate(rate);
    }

    /** Where playback is, in microseconds of media time; 0 before anything plays. */
    public long currentMediaUs() {
        return playback == null ? 0 : playback.positionUs();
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
        if (playback == null || parkedAtMs != 0 || (phase != Phase.PLAYING && phase != Phase.OPENING)) {
            return;
        }
        playback.acquireFrame().ifPresent(texture::upload);
    }

    /**
     * Places this screen's sound for the listener; called every client tick while playing.
     *
     * @param nearest the screen showing this video closest to the listener: this one, or one following it
     */
    public void placeAudio(double listenerX, double listenerY, double listenerZ, ScreenGeometry nearest) {
        if (playback == null) {
            return;
        }
        double[] at = fullscreen ? new double[] {listenerX, listenerY, listenerZ}
                : nearest.closestPoint(listenerX, listenerY, listenerZ);
        // A few line probes per second are enough for walking speed; easing hides the steps.
        if (fullscreen) {
            occlusion = 0;
        } else if (++occlusionTicks % OCCLUSION_EVERY_TICKS == 0) {
            double measured = context.occlusion(new double[] {listenerX, listenerY, listenerZ}, at);
            occlusion += (measured - occlusion) * 0.5;
        }
        float gain = screen.settings().volume() * context.volume();
        playback.place(at[0], at[1], at[2], gain, screen.settings().hearRadius(), (float) pitch, occlusion);
    }

    private void fail(String message) {
        stopMedia();
        texture.close();
        error = message == null || message.isBlank() ? "Playback failed" : message;
        problem = PlaybackProblem.classify(error);
        failedPlatform = resolved != null ? resolved.platform() : context.resolver().platformFor(screen.media().url());
        CollinsClient.LOG.warn("Screen \"{}\" cannot play: {}", screen.name(), error);
        phase = Phase.FAILED;
        failedAtMs = System.currentTimeMillis();
        context.resolver().invalidate(screen.media().url());
        resolved = null;
    }

    private void stopMedia() {
        if (playback != null) {
            playback.close();
            playback = null;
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
