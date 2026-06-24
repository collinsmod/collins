package org.sawiq.collins.fabric.client.video.source;

import org.sawiq.collins.fabric.client.video.screen.VideoPlayer;

import java.util.Locale;

/**
 * Decides whether a given URL should be streamed directly to FFmpeg,
 * progressively downloaded (tee to disk while playing), or fully cached
 * to disk before playback. Extracted from {@link VideoPlayer} to keep the
 * playback loop focused on decoding, not on policy.
 *
 * <h2>Decision matrix</h2>
 * <pre>
 *  preferStreaming | supportsRange | video/* | Decision
 *  ────────────────┼────────────────┼─────────┼──────────────────────
 *  false           | *              | *       | CACHE
 *  true            | yes            | yes     | STREAM (direct HTTP to FFmpeg)
 *  true            | no             | yes     | PROGRESSIVE (tee to disk + pipe to FFmpeg)
 *  true            | *              | no      | CACHE (non-video, HTML, etc.)
 * </pre>
 *
 * <h2>Fallback contract</h2>
 * If FFmpeg fails to open a STREAM URL, {@link VideoPlayer} retries through
 * the disk-cache path. PROGRESSIVE URLs are already teeing to disk, so a
 * failure there falls back to waiting for the tee to finish, then re-opening
 * the local file.
 */
public final class StreamPolicy {

    private StreamPolicy() {
    }

    public enum Mode {
        /** Stream directly over HTTP — no disk I/O. Requires Range support. */
        STREAM,
        /** Tee download to disk while piping bytes to FFmpeg. No Range needed. */
        PROGRESSIVE,
        /** Download to disk first, then play from local file. */
        CACHE,
    }

    /**
     * Record carrying the decision and a human-readable reason for debug logs.
     */
    public record Decision(Mode mode, String reason) {

        /** Convenience: true when mode is STREAM (direct HTTP, no disk I/O). */
        public boolean stream() {
            return mode == Mode.STREAM;
        }

        /** Convenience: true when mode is PROGRESSIVE or STREAM. */
        public boolean avoidsFullCache() {
            return mode == Mode.STREAM || mode == Mode.PROGRESSIVE;
        }
    }

    /**
     * Evaluates whether the given probe result qualifies for streaming,
     * progressive download, or full caching.
     *
     * @param pr              the probe result from {@link UrlResolver#probeUrl}
     * @param url             the final URL after redirects
     * @param preferStreaming whether streaming is enabled in config
     * @return a {@link Decision}; never {@code null}
     */
    public static Decision evaluate(UrlResolver.ProbeResult pr, String url, boolean preferStreaming) {
        if (!preferStreaming) {
            return new Decision(Mode.CACHE, "streaming disabled in config");
        }
        if (pr == null) {
            return new Decision(Mode.CACHE, "probe result is null");
        }
        if (!pr.isHttp) {
            return new Decision(Mode.CACHE, "not an HTTP URL");
        }
        if (pr.contentDisposition != null && !pr.contentDisposition.isBlank()) {
            return new Decision(Mode.CACHE, "Content-Disposition present: " + pr.contentDisposition);
        }
        if (UrlResolver.isDropboxDownloadUrl(url)) {
            return new Decision(Mode.CACHE, "Dropbox download URL");
        }
        String ctLower = pr.contentType != null ? pr.contentType.toLowerCase(Locale.ROOT) : "";
        if (ctLower.startsWith("text/html")) {
            return new Decision(Mode.CACHE, "HTML content-type");
        }
        if (!ctLower.startsWith("video/")) {
            return new Decision(Mode.CACHE, "non-video content-type: " + pr.contentType);
        }
        // Video/* confirmed. Now decide based on Range support.
        if (pr.supportsRange) {
            return new Decision(Mode.STREAM, "eligible: video/* + Range support");
        }
        return new Decision(Mode.PROGRESSIVE, "eligible: video/* without Range → progressive tee");
    }
}
