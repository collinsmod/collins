package org.sawiq.collins.client.resolve;

import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Playable tracks behind a page URL, as returned by a resolver.
 *
 * @param durationMs   0 when live or unknown
 * @param videos       candidate video inputs; each may also carry audio ({@link VideoTrack#hasAudio()})
 * @param audios       separate audio inputs, used when the chosen video has none
 * @param headers      request headers every track needs (Referer, Origin…)
 * @param expiresAtMs  wall-clock time after which URLs must be resolved again, 0 when they do not expire
 */
public record ResolvedMedia(String platform, String title, long durationMs, boolean live, List<VideoTrack> videos,
                            List<AudioTrack> audios, Map<String, String> headers, long expiresAtMs) {

    public ResolvedMedia {
        Objects.requireNonNull(platform, "platform");
        title = title == null ? "" : title;
        videos = List.copyOf(videos);
        audios = List.copyOf(audios);
        headers = Map.copyOf(headers);
        if (videos.isEmpty() && audios.isEmpty()) {
            throw new IllegalArgumentException("Resolved media without any track");
        }
    }

    /**
     * @param height  0 when unknown (for example a plain file before probing)
     * @param codec   short codec family: {@code h264}, {@code vp9}, {@code av1}, {@code hevc} or empty
     * @param bitrate bits per second, 0 when unknown
     * @param format  demuxer hint ({@code hls}) for URLs without a telling extension, empty to probe
     */
    public record VideoTrack(String url, int width, int height, double fps, String codec, long bitrate, boolean hasAudio,
                             String format) {
        public VideoTrack {
            Objects.requireNonNull(url, "url");
            codec = codec == null ? "" : codec;
            format = format == null ? "" : format;
        }

        public static VideoTrack muxed(String url) {
            return new VideoTrack(url, 0, 0, 0, "", 0, true, "");
        }
    }

    /** @param language BCP-47 tag or empty */
    public record AudioTrack(String url, String codec, long bitrate, String language, boolean isDefault, String format) {
        public AudioTrack {
            Objects.requireNonNull(url, "url");
            codec = codec == null ? "" : codec;
            language = language == null ? "" : language;
            format = format == null ? "" : format;
        }
    }

    public static ResolvedMedia single(String platform, String url, String title) {
        return new ResolvedMedia(platform, title, 0, false, List.of(VideoTrack.muxed(url)), List.of(), Map.of(), 0);
    }
}
