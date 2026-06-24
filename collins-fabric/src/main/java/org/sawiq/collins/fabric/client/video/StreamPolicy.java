package org.sawiq.collins.fabric.client.video;

import java.util.Locale;

/**
 * Decides whether a given URL should be streamed directly to FFmpeg or
 * cached to disk first. Extracted from {@link VideoPlayer} to keep the
 * playback loop focused on decoding, not on policy.
 *
 * <h2>Streaming criteria</h2>
 * A URL is eligible for direct streaming when <em>all</em> hold:
 * <ul>
 *   <li>{@code preferStreaming} is enabled in config</li>
 *   <li>The server supports HTTP Range requests</li>
 *   <li>Content-Type is {@code video/*}</li>
 *   <li>No Content-Disposition header (attachment downloads go to cache)</li>
 *   <li>Not a Dropbox download URL (Dropbox's CDN often closes connections early)</li>
 *   <li>Not HTML</li>
 * </ul>
 *
 * <h2>Fallback contract</h2>
 * If FFmpeg fails to open a stream-eligible URL, {@link VideoPlayer} retries
 * the same URL through the disk-cache path. This class is stateless; the
 * retry logic lives in the player.
 */
public final class StreamPolicy {

    private StreamPolicy() {
    }

    /**
     * Record carrying the decision and a human-readable reason for debug logs.
     */
    public record Decision(boolean stream, String reason) {
    }

    /**
     * Evaluates whether the given probe result qualifies for direct streaming.
     *
     * @param pr            the probe result from {@link UrlResolver#probeUrl}
     * @param url           the final URL after redirects
     * @param preferStreaming whether streaming is enabled in config
     * @return a {@link Decision}; never {@code null}
     */
    public static Decision evaluate(UrlResolver.ProbeResult pr, String url, boolean preferStreaming) {
        if (!preferStreaming) {
            return new Decision(false, "streaming disabled in config");
        }
        if (pr == null) {
            return new Decision(false, "probe result is null");
        }
        if (!pr.isHttp) {
            return new Decision(false, "not an HTTP URL");
        }
        if (!pr.supportsRange) {
            return new Decision(false, "server does not support Range requests");
        }
        if (pr.contentDisposition != null && !pr.contentDisposition.isBlank()) {
            return new Decision(false, "Content-Disposition present: " + pr.contentDisposition);
        }
        if (UrlResolver.isDropboxDownloadUrl(url)) {
            return new Decision(false, "Dropbox download URL");
        }
        String ctLower = pr.contentType != null ? pr.contentType.toLowerCase(Locale.ROOT) : "";
        if (ctLower.startsWith("text/html")) {
            return new Decision(false, "HTML content-type");
        }
        if (!ctLower.startsWith("video/")) {
            return new Decision(false, "non-video content-type: " + pr.contentType);
        }
        return new Decision(true, "eligible: video/* + Range support");
    }
}
