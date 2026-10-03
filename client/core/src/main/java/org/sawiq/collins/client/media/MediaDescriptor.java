package org.sawiq.collins.client.media;

import com.google.gson.JsonObject;
import java.util.Map;
import java.util.Objects;

/**
 * Exactly what the native engine should open.
 *
 * @param video       main input; may also carry the audio
 * @param audio       separate audio input (YouTube adaptive formats), or null
 * @param startUs     position to start from
 * @param mono        mono output for positional world audio, stereo for fullscreen
 * @param rgbaBox     when set, frames arrive as RGBA scaled to fit inside it; null for planar YUV
 */
public record MediaDescriptor(Track video, Track audio, long startUs, HardwareDecode hardwareDecode, boolean mono,
                              NetworkSettings network, Box rgbaBox) {

    /** Largest picture size wanted, in pixels. */
    public record Box(int maxWidth, int maxHeight) {
        public Box {
            if (maxWidth < 2 || maxHeight < 2) {
                throw new IllegalArgumentException("Box too small: " + maxWidth + "x" + maxHeight);
            }
        }
    }

    /**
     * One input URL plus request headers the CDN expects (Referer, Origin…).
     *
     * @param format demuxer hint such as {@code hls}, empty to let the engine probe
     */
    public record Track(String url, Map<String, String> headers, String format) {
        public Track {
            Objects.requireNonNull(url, "url");
            headers = Map.copyOf(headers);
            format = format == null ? "" : format;
        }

        public static Track of(String url) {
            return new Track(url, Map.of(), "");
        }
    }

    public enum HardwareDecode {
        AUTO, ALWAYS, NEVER
    }

    /**
     * @param proxy          {@code socks5://host:port}, {@code http://host:port} or empty
     * @param allowPlainHttp only when the server explicitly allows http media
     * @param allowPrivate   LAN addresses; only for a player's own personal screens, never for server URLs
     */
    public record NetworkSettings(String proxy, boolean allowPlainHttp, boolean allowPrivate) {
        public static final NetworkSettings DIRECT = new NetworkSettings("", false, false);
    }

    public MediaDescriptor {
        if (video == null && audio == null) {
            throw new IllegalArgumentException("A descriptor needs at least one track");
        }
        Objects.requireNonNull(hardwareDecode, "hardwareDecode");
        Objects.requireNonNull(network, "network");
        startUs = Math.max(0, startUs);
    }

    public MediaDescriptor withStart(long newStartUs) {
        return new MediaDescriptor(video, audio, newStartUs, hardwareDecode, mono, network, rgbaBox);
    }

    String toJson() {
        JsonObject json = new JsonObject();
        if (video != null) {
            json.add("video", track(video));
        }
        if (audio != null) {
            json.add("audio", track(audio));
        }
        json.addProperty("startUs", startUs);
        json.addProperty("hwDecode", hardwareDecode.name().toLowerCase(java.util.Locale.ROOT));
        json.addProperty("audioChannels", mono ? 1 : 2);
        json.addProperty("audioRate", MediaSession.AUDIO_RATE);
        JsonObject net = new JsonObject();
        net.addProperty("proxy", network.proxy());
        net.addProperty("allowPlainHttp", network.allowPlainHttp());
        net.addProperty("allowPrivate", network.allowPrivate());
        json.add("net", net);
        if (rgbaBox != null) {
            JsonObject rgba = new JsonObject();
            rgba.addProperty("maxWidth", rgbaBox.maxWidth());
            rgba.addProperty("maxHeight", rgbaBox.maxHeight());
            json.add("rgba", rgba);
        }
        return json.toString();
    }

    private static JsonObject track(Track track) {
        JsonObject json = new JsonObject();
        json.addProperty("url", track.url());
        JsonObject headers = new JsonObject();
        track.headers().forEach(headers::addProperty);
        json.add("headers", headers);
        if (!track.format().isEmpty()) {
            json.addProperty("format", track.format());
        }
        return json;
    }
}
