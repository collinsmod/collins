package org.sawiq.collins.fabric.client.video.source;

import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Platform URL classification and ID extraction.
 * Extracted from {@link YouTubeResolver} to separate URL detection logic
 * from the resolution and download pipeline.
 */
public final class PlatformDetector {

    private PlatformDetector() {
    }

    /**
     * Single-source-of-truth platform classifier for any URL we know how to
     * resolve via yt-dlp + ffmpeg. Each entry carries the on-disk cache
     * subdirectory (relative to {@code collins-cache/}).
     */
    public enum Platform {
        YOUTUBE("youtube"),
        TWITCH("twitch"),
        RUTUBE("rutube"),
        VK("vk");

        public final String cacheSubdir;

        Platform(String cacheSubdir) {
            this.cacheSubdir = cacheSubdir;
        }
    }

    private static final Pattern YOUTUBE_PATTERN = Pattern.compile(
        "(?:https?://)?(?:www\\.|m\\.)?(?:youtube\\.com/watch\\?v=|youtu\\.be/|youtube\\.com/embed/|youtube\\.com/v/|youtube\\.com/shorts/|youtube\\.com/live/)([a-zA-Z0-9_-]{11})"
    );
    private static final Pattern TWITCH_CHANNEL_PATTERN = Pattern.compile(
        "(?:https?://)?(?:www\\.)?twitch\\.tv/(?!directory|downloads|jobs|p/|settings|inventory|wallet)([a-zA-Z0-9_]+)(?:[/?#].*)?"
    );

    // RuTube videos use a 32-char lowercase hex id under several path prefixes.
    // Mirrors the canonical match in yt-dlp's RutubeIE._VALID_URL.
    private static final Pattern RUTUBE_PATTERN = Pattern.compile(
        "(?:https?://)?(?:www\\.)?rutube\\.ru/(?:(?:live/)?video(?:/private)?|(?:play/)?embed|shorts)/([0-9a-f]{32})"
    );

    // VK videos always reference a (owner_id)_(video_id) pair. Owner can be
    // negative (group/community). Hosts: vk.com, m.vk.com, vkvideo.ru, m.vkvideo.ru.
    // Mirrors the relevant subset of yt-dlp's VKVideoIE._VALID_URL.
    private static final Pattern VK_PATTERN = Pattern.compile(
        "(?:https?://)?(?:(?:www\\.|m\\.|new\\.)?vk\\.com|(?:www\\.|m\\.)?vkvideo\\.ru)/(?:video|clip|video_ext\\.php\\?[^#]*?\\boid=(-?\\d+)[^#]*?\\bid=(\\d+)|[^?#]*?\\bz=video)(-?\\d+_\\d+)?"
    );

    // ==================== Platform detection ====================

    public static boolean isYouTubeUrl(String url) {
        if (url == null || url.isBlank()) return false;
        String u = url.toLowerCase(Locale.ROOT);
        return u.contains("youtube.com") || u.contains("youtu.be");
    }

    public static boolean isTwitchUrl(String url) {
        if (url == null || url.isBlank()) return false;
        return url.toLowerCase(Locale.ROOT).contains("twitch.tv");
    }

    public static boolean isRuTubeUrl(String url) {
        if (url == null || url.isBlank()) return false;
        return url.toLowerCase(Locale.ROOT).contains("rutube.ru");
    }

    public static boolean isVKUrl(String url) {
        if (url == null || url.isBlank()) return false;
        String u = url.toLowerCase(Locale.ROOT);
        return u.contains("vk.com/video")
            || u.contains("vk.com/clip")
            || u.contains("vk.com/video_ext.php")
            || u.contains("vkvideo.ru");
    }

    public static boolean isSupportedPlatformUrl(String url) {
        return isYouTubeUrl(url) || isTwitchUrl(url) || isRuTubeUrl(url) || isVKUrl(url);
    }

    /**
     * Resolves a URL to its {@link Platform} or {@code null} if we don't
     * know how to handle it. Order matters - host checks are mutually
     * exclusive, so the order is irrelevant for correctness, but YouTube
     * is checked first because it's the hottest path.
     */
    public static Platform classifyPlatform(String url) {
        if (isYouTubeUrl(url)) return Platform.YOUTUBE;
        if (isTwitchUrl(url)) return Platform.TWITCH;
        if (isRuTubeUrl(url)) return Platform.RUTUBE;
        if (isVKUrl(url)) return Platform.VK;
        return null;
    }

    // ==================== ID extraction ====================

    public static String extractVideoId(String url) {
        if (url == null) return null;
        Matcher m = YOUTUBE_PATTERN.matcher(url);
        if (m.find()) {
            return m.group(1);
        }
        return null;
    }

    public static String extractTwitchChannel(String url) {
        if (url == null) return null;
        Matcher m = TWITCH_CHANNEL_PATTERN.matcher(url);
        if (m.matches()) {
            return m.group(1);
        }
        return null;
    }

    /** RuTube id is a 32-char lowercase hex string. */
    public static String extractRuTubeId(String url) {
        if (url == null) return null;
        Matcher m = RUTUBE_PATTERN.matcher(url);
        if (m.find()) {
            return m.group(1);
        }
        return null;
    }

    /**
     * VK videos are addressed by {@code <ownerId>_<videoId>}. The pattern
     * captures the pair either from the {@code /video<owner>_<id>}-style
     * path (group 3) or from the {@code video_ext.php?oid=...&id=...}
     * variant (groups 1 + 2). Returns the canonical
     * {@code <owner>_<id>} string, or {@code null} if the URL is malformed.
     */
    public static String extractVKId(String url) {
        if (url == null) return null;
        Matcher m = VK_PATTERN.matcher(url);
        if (!m.find()) return null;

        String ownerIdPair = m.group(3);
        if (ownerIdPair != null && !ownerIdPair.isBlank()) {
            return ownerIdPair;
        }
        String oid = m.group(1);
        String id = m.group(2);
        if (oid != null && id != null) {
            return oid + "_" + id;
        }
        return null;
    }

    /**
     * Returns the canonical source-id for the given URL on its platform, or
     * {@code null} if the URL doesn't belong to a known platform or the id
     * could not be extracted. Used as the cache-key suffix.
     */
    public static String extractPlatformId(Platform platform, String url) {
        if (platform == null || url == null) return null;
        return switch (platform) {
            case YOUTUBE -> extractVideoId(url);
            case TWITCH -> extractTwitchChannel(url);
            case RUTUBE -> extractRuTubeId(url);
            case VK -> extractVKId(url);
        };
    }
}
