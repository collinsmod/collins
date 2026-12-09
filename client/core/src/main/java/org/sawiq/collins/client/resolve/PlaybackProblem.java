package org.sawiq.collins.client.resolve;

import java.util.Locale;

/**
 * What kind of trouble a failed screen is in, so the player gets advice instead of a raw error. Platforms that
 * are often blocked or throttled for some players (YouTube, Twitch) get a hint about the proxy setting.
 */
public enum PlaybackProblem {
    /** The platform or file host could not be reached at all. */
    UNREACHABLE,
    /** Reached, but the platform refuses to serve this player (blocks, bot checks, region locks). */
    REFUSED,
    /** The video is gone, private or not a video. */
    UNAVAILABLE,
    OTHER;

    private static final String[] NETWORK = {"did not answer", "timed out", "timeout", "connection", "host not found",
            "dns", "unreachable", "network", "reset", "tls", "certificate"};
    private static final String[] REFUSAL = {"http 403", "http 429", "sign in", "not a bot", "blocked", "region",
            "country"};
    private static final String[] GONE = {"not available", "private", "removed", "no longer shared", "no playable",
            "does not exist", "http 404", "http 410", "folders cannot", "drm"};

    public static PlaybackProblem classify(String message) {
        String text = message == null ? "" : message.toLowerCase(Locale.ROOT);
        if (containsAny(text, GONE)) {
            return UNAVAILABLE;
        }
        if (containsAny(text, REFUSAL)) {
            return REFUSED;
        }
        return containsAny(text, NETWORK) ? UNREACHABLE : OTHER;
    }

    /** Whether a proxy is the usual way around this problem on {@code platform}. */
    public boolean proxyMayHelp(String platform) {
        boolean oftenBlocked = platform.equals("youtube") || platform.equals("twitch");
        return oftenBlocked && (this == UNREACHABLE || this == REFUSED);
    }

    private static boolean containsAny(String text, String[] needles) {
        for (String needle : needles) {
            if (text.contains(needle)) {
                return true;
            }
        }
        return false;
    }
}
