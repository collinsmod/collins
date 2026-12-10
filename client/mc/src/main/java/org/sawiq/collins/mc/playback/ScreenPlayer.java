package org.sawiq.collins.mc.playback;

import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import org.sawiq.collins.client.media.MediaDescriptor;
import org.sawiq.collins.client.media.MediaException;
import org.sawiq.collins.client.media.MediaSession;
import org.sawiq.collins.client.resolve.LocalFiles;
import org.sawiq.collins.client.resolve.PlaybackProblem;
import org.sawiq.collins.client.resolve.QualityPolicy;
import org.sawiq.collins.client.resolve.ResolvedMedia;
import org.sawiq.collins.client.sync.DriftPolicy;
import org.sawiq.collins.client.sync.SeekLead;
import org.sawiq.collins.client.sync.WallClock;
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
    /** How far ahead to open and to seek, learned from how long the network took; shared by all screens. */
    private static final SeekLead OPEN_LEAD = new SeekLead(2_500);
    private static final SeekLead SEEK_LEAD = new SeekLead(800);
    /**
     * How much before the timeline reaches a held position the start is let go: ticks come every 50 ms and the
     * first sound takes a moment to come out. Learned from the drift seen shortly after each start.
     */
    private static long startEarlyMs = 60;
    private static final long START_SETTLE_MS = 500;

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
    /** Media time a held start waits at, or -1 when not holding. */
    private long holdAtMs = -1;
    private SeekLead holdLead;
    private long holdReadyAtMs;
    /** Set when a held start had to begin before its data was there; cleared once it plays. */
    private long startedUnreadyAtMs;
    private boolean nudging;
    /** When the last held start was let go, until its drift has been measured once. */
    private long startedAtMs;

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
        if (screen != null && screen.timeline().hasKnownDuration() && !next.timeline().hasKnownDuration()) {
            // The same link was shown again and the timeline forgot its length; tell it once more.
            durationReported = false;
        }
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
        String url = screen.media().url();
        if (resolved == null) {
            pendingResolve = LocalFiles.isFileUrl(url) ? resolveLocalFile(url) : context.resolver().resolve(url);
        }
        phase = Phase.RESOLVING;
    }

    /** Files open only for the player's own screens; one sent by a server is refused without touching the disk. */
    private CompletableFuture<ResolvedMedia> resolveLocalFile(String url) {
        if (!context.mayOpenLocalFile(screen)) {
            return CompletableFuture.failedFuture(new MediaException("Local files play only on personal screens"));
        }
        try {
            return CompletableFuture.completedFuture(LocalFiles.resolve(url));
        } catch (MediaException e) {
            return CompletableFuture.failedFuture(e);
        }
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
        long target = Math.max(0, targetPositionMs());
        long landing = sharesTimeline() ? landingAhead(target, OPEN_LEAD) : target;
        long startUs = media.live() ? 0 : landing * 1000;
        int boxHeight = Math.max(144, targetHeight);
        boolean localFile = LocalFiles.isFileUrl(screen.media().url()) && context.mayOpenLocalFile(screen);
        MediaDescriptor.NetworkSettings network = localFile ? context.network().withFiles() : context.network();
        MediaDescriptor descriptor = new MediaDescriptor(video, separateAudio, startUs, context.hardwareDecode(), true,
                network, new MediaDescriptor.Box(boxHeight * 2, boxHeight));
        try {
            playback = MediaPlayback.open(descriptor, context.audio());
        } catch (MediaException e) {
            fail(e.getMessage());
            return;
        }
        sessionUrl = screen.media().url();
        videoHeight = choice.video() == null ? 0 : choice.video().height();
        seenEpoch = screen.timeline().epoch();
        lastSeekWallMs = WallClock.nowMs();
        holdAtMs = -1;
        if (!media.live() && landing != target) {
            hold(landing, OPEN_LEAD);
        }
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
        if (!durationReported && !screen.timeline().hasKnownDuration()) {
            reportDuration(playback.info());
        }
        Timeline timeline = screen.timeline();
        if (resolved != null && resolved.live()) {
            playback.setPaused(timeline.paused());
            return;
        }
        long target = targetPositionMs();
        if (timeline.epoch() != seenEpoch) {
            seenEpoch = timeline.epoch();
            seekTo(target);
            return;
        }
        if (holdAtMs >= 0) {
            if (sharesTimeline()) {
                continueHold(target);
            } else {
                // Paused or switched to "each on their own" while waiting ahead: go to the exact spot instead.
                seekTo(target);
            }
            return;
        }
        playback.setPaused(timeline.paused());
        noteLateStart();
        if (!sharesTimeline()) {
            setPitch(1.0);
            return;
        }
        long local = playback.positionUs() / 1000;
        long sinceSeek = WallClock.nowMs() - lastSeekWallMs;
        learnStartDelay(target - local);
        DriftPolicy.Correction correction = DriftPolicy.decide(local, target, sinceSeek, nudging);
        nudging = correction instanceof DriftPolicy.Nudge;
        switch (correction) {
            case DriftPolicy.None none -> setPitch(1.0);
            case DriftPolicy.Nudge nudge -> setPitch(nudge.rate());
            case DriftPolicy.Seek seek -> seekTo(seek.targetMs());
        }
    }

    /** Whether this screen plays along a running shared timeline, as opposed to paused or everyone on their own. */
    private boolean sharesTimeline() {
        return !screen.timeline().paused() && screen.mode() != PlaybackMode.LOCAL;
    }

    /**
     * Jumps to the shared position. While the timeline runs the jump goes a little ahead and waits there, so
     * playback starts in step with everyone else instead of behind by however long loading took.
     */
    private void seekTo(long targetMs) {
        long landing = sharesTimeline() ? landingAhead(targetMs, SEEK_LEAD) : targetMs;
        playback.seek(Math.max(0, landing) * 1000);
        lastSeekWallMs = WallClock.nowMs();
        setPitch(1.0);
        nudging = false;
        startedUnreadyAtMs = 0;
        startedAtMs = 0;
        holdAtMs = -1;
        if (landing != targetMs) {
            hold(landing, SEEK_LEAD);
        } else {
            playback.setPaused(screen.timeline().paused());
        }
    }

    /** {@code targetMs} plus the learned lead, or {@code targetMs} itself where a lead would run past the end. */
    private long landingAhead(long targetMs, SeekLead lead) {
        long landing = targetMs + lead.leadMs();
        Timeline timeline = screen.timeline();
        return timeline.hasKnownDuration() && landing >= timeline.durationMs() ? targetMs : landing;
    }

    private void hold(long atMs, SeekLead lead) {
        holdAtMs = atMs;
        holdLead = lead;
        holdReadyAtMs = 0;
        playback.setPaused(true);
    }

    /** Waits at the landing point until the shared timeline reaches it, then starts and learns from the wait. */
    private void continueHold(long targetMs) {
        long now = WallClock.nowMs();
        if (holdReadyAtMs == 0 && playback.isPrimed()) {
            holdReadyAtMs = now;
        }
        if (targetMs + startEarlyMs < holdAtMs) {
            playback.setPaused(true);
            return;
        }
        if (holdReadyAtMs != 0) {
            holdLead.readyEarly(now - holdReadyAtMs);
        } else {
            startedUnreadyAtMs = now;
        }
        holdAtMs = -1;
        lastSeekWallMs = now;
        startedAtMs = now;
        playback.setPaused(false);
    }

    /** Half a second after a held start, its remaining drift says how early the next start should be. */
    private void learnStartDelay(long driftMs) {
        if (startedAtMs == 0 || startedUnreadyAtMs != 0 || WallClock.nowMs() - startedAtMs < START_SETTLE_MS) {
            return;
        }
        startedAtMs = 0;
        startEarlyMs = Math.clamp(startEarlyMs + driftMs / 2, 0, 300);
    }

    /** A start that had to wait for data tells the lead it was too short. */
    private void noteLateStart() {
        if (startedUnreadyAtMs != 0 && playback.isPrimed()) {
            holdLead.readyLate(WallClock.nowMs() - startedUnreadyAtMs);
            startedUnreadyAtMs = 0;
            // Its drift comes from the missing data, not from the start delay; learning from it would overshoot.
            startedAtMs = 0;
        }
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

    /** Turns an unexpected exception into an ordinary failure of this screen, logged once with its trace. */
    public void failOnError(RuntimeException e) {
        if (phase != Phase.FAILED) {
            CollinsClient.LOG.error("Screen \"{}\" hit an internal error", screen.name(), e);
            fail("Internal error: " + e.getClass().getSimpleName());
        }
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
