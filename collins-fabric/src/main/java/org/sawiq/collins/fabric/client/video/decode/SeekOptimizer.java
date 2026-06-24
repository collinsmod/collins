package org.sawiq.collins.fabric.client.video.decode;

import org.sawiq.collins.fabric.client.video.screen.VideoPlayer;

import org.bytedeco.javacv.FFmpegFrameGrabber;
import org.bytedeco.javacv.Frame;

import java.util.Locale;

/**
 * Optimised seek logic for both streamed and local-file content.
 * <p>
 * Extracted from {@link VideoPlayer#playOnce} to isolate seek strategy:
 * <ul>
 *   <li><b>Pre-input seek</b> — sets the {@code ss} format option before
 *       {@code start()} so FFmpeg can use HTTP Range (or byte-seek for
 *       local files) to position the input closer to the target <em>before</em>
 *       the demuxer opens.  This avoids downloading and discarding the
 *       prefix of the file.</li>
 *   <li><b>Adaptive skip budget</b> — after {@code setTimestamp()} lands on
 *       the nearest keyframe, a short video-only skip loop
 *       ({@code grabImage()}) closes the remaining gap.  For gaps &gt; 3 s
 *       the loop is skipped entirely and playback starts from the keyframe;
 *       the pacing layer absorbs the offset.  For small gaps the loop runs
 *       with a shorter time budget on network sources (1 s) and a longer
 *       one on local files (4 s).</li>
 *   <li><b>Video-only skip</b> — uses {@code grabImage()} instead of
 *       {@code grab()} to avoid audio decode / buffer overhead during the
 *       skip phase.</li>
 * </ul>
 *
 * <h2>Comparison with Dream Displays</h2>
 * Dream Displays seeks at the demuxer level
 * ({@code ictx.seek(start_micros, ..start_micros)} — equivalent to
 * {@code avformat_seek_file} with backward flag) and does <em>not</em>
 * perform frame-by-frame skipping at all.  This class follows the same
 * philosophy for large gaps while keeping a short skip loop for accuracy
 * on small gaps.
 */
public final class SeekOptimizer {

    private SeekOptimizer() {
    }

    /**
     * Gap (in milliseconds) above which the frame-by-frame skip loop is
     * skipped entirely and playback starts from the nearest keyframe.
     */
    static final long SKIP_LOOP_THRESHOLD_MS = 3000L;

    /**
     * Time budget for the skip loop on network (HTTP) sources.
     */
    static final long HTTP_SKIP_BUDGET_NS = 1_000_000_000L; // 1 s

    /**
     * Time budget for the skip loop on local files.
     */
    static final long LOCAL_SKIP_BUDGET_NS = 4_000_000_000L; // 4 s

    // ─── Pre-input seek ──────────────────────────────────────────────────

    /**
     * Sets the {@code ss} (start time) format option on the grabber
     * <em>before</em> {@code start()} is called.
     * <p>
     * For HTTP sources with Range support this causes FFmpeg to issue a
     * {@code Range: bytes=N-} request that positions the stream near the
     * target timestamp <em>before</em> the demuxer probes the container,
     * avoiding a full download from byte 0.  For local files FFmpeg uses
     * {@code lseek()} to skip bytes.
     * <p>
     * If the underlying FFmpeg build does not recognise {@code ss} as a
     * format-level AVOption (it is normally a CLI-level option handled by
     * {@code ffmpeg.c}), the call is a silent no-op and the post-open
     * {@code setTimestamp()} in {@link #performSeek} still works.
     *
     * @param g       the grabber, <em>not yet started</em>
     * @param seekMs  target position in milliseconds (≥ 0)
     */
    public static void applyPreSeek(FFmpegFrameGrabber g, long seekMs) {
        if (g == null || seekMs <= 0) return;
        try {
            g.setOption("ss", String.format(Locale.ROOT, "%.3f", seekMs / 1000.0));
        } catch (Exception ignored) {
        }
    }

    // ─── Post-open seek ──────────────────────────────────────────────────

    /**
     * Result of a seek operation.
     *
     * @param landed   whether {@code setTimestamp} succeeded and the grabber
     *                 is positioned at or near the target
     * @param actualUs the actual position after seek, in microseconds
     *                 (may be negative if unknown)
     * @param gapMs    the remaining gap between actual and target, in ms
     *                 (positive = before target, 0 = at target,
     *                  negative = past target)
     * @param skipped  number of frames decoded during the skip loop
     */
    public record SeekResult(boolean landed, long actualUs, long gapMs, int skipped) {
        /** No seek was performed (seekMs was 0 or seek failed). */
        static final SeekResult NONE = new SeekResult(false, -1, 0, 0);
    }

    /**
     * Performs the post-open seek: calls {@code setTimestamp()} to jump to
     * the nearest keyframe, then optionally runs a short video-only skip
     * loop to close the remaining gap.
     * <p>
     * This replaces the inline seek logic previously in {@code VideoPlayer.playOnce}.
     *
     * @param g             the grabber, already started
     * @param seekTargetUs  target position in microseconds
     * @param isHttp        whether the source is a network (HTTP) URL
     * @param running       supplier: whether the player is still running
     *                      (checked per-frame in the skip loop)
     * @param sessionId     the current playback session id
     * @param mySessionId   the session id of this playback attempt
     * @return a {@link SeekResult}; never {@code null}
     */
    public static SeekResult performSeek(
            FFmpegFrameGrabber g,
            long seekTargetUs,
            boolean isHttp,
            SeekLoopGuard guard
    ) {
        if (g == null || seekTargetUs <= 0) return SeekResult.NONE;

        // Step 1: demuxer-level seek to nearest keyframe
        try {
            g.setTimestamp(seekTargetUs);
        } catch (Exception e) {
            return SeekResult.NONE;
        }

        // Step 2: check where we landed
        long nowUs;
        try {
            nowUs = g.getTimestamp();
        } catch (Exception e) {
            nowUs = -1;
        }

        if (nowUs < 0) {
            // Position unknown — assume we're close enough
            return new SeekResult(true, -1, 0, 0);
        }

        long gapUs = seekTargetUs - nowUs;
        long gapMs = gapUs / 1000L;

        // Step 3: decide whether to do a frame-by-frame skip
        if (gapMs > SKIP_LOOP_THRESHOLD_MS) {
            // Large gap: skip the loop, start from keyframe.
            // The pacer/clock will handle the offset.
            return new SeekResult(true, nowUs, gapMs, 0);
        }

        if (gapUs <= 50_000L) {
            // Already at or past the target — no skip needed
            return new SeekResult(true, nowUs, gapMs, 0);
        }

        // Step 4: small gap — do a quick video-only skip
        long budgetNs = isHttp ? HTTP_SKIP_BUDGET_NS : LOCAL_SKIP_BUDGET_NS;
        int skipped = 0;
        long startNs = System.nanoTime();

        try {
            while (guard.shouldContinue()) {
                if (System.nanoTime() - startNs > budgetNs) break;

                Frame f = g.grabImage(); // video-only, no audio processing
                if (f == null) break;

                long ts = f.timestamp;
                if (ts <= 0) {
                    try { ts = g.getTimestamp(); } catch (Exception ignored) { ts = 0; }
                }

                if (ts >= seekTargetUs - 50_000L) break;
                skipped++;
            }
        } catch (Exception ignored) {
        }

        long finalUs;
        try {
            finalUs = g.getTimestamp();
        } catch (Exception e) {
            finalUs = nowUs;
        }
        long finalGapMs = (seekTargetUs - finalUs) / 1000L;

        return new SeekResult(true, finalUs, finalGapMs, skipped);
    }

    /**
     * Functional interface checked per-frame in the skip loop.
     * Encapsulates the {@code running && sessionId == mySessionId} guard
     * without exposing VideoPlayer internals.
     */
    @FunctionalInterface
    public interface SeekLoopGuard {
        boolean shouldContinue();
    }
}
