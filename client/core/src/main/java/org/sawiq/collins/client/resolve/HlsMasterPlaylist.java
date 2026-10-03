package org.sawiq.collins.client.resolve;

import java.net.URI;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Minimal HLS master playlist reader: variant streams and audio renditions.
 *
 * <p>The engine always opens a single media playlist, so quality is chosen here rather than by the demuxer,
 * which would otherwise probe every variant at startup.
 */
public final class HlsMasterPlaylist {

    private static final Pattern ATTRIBUTE = Pattern.compile("([A-Z0-9-]+)=(\"[^\"]*\"|[^,]*)");
    private static final int MAX_VARIANTS = 64;

    private HlsMasterPlaylist() {
    }

    public static boolean isMaster(String playlist) {
        return playlist.contains("#EXT-X-STREAM-INF");
    }

    /** Parses variants; relative URIs are resolved against {@code baseUrl}. */
    public static ResolvedMedia parse(String platform, String title, String baseUrl, String playlist, Map<String, String> headers) {
        URI base = URI.create(baseUrl);
        Map<String, List<ResolvedMedia.AudioTrack>> audioGroups = new HashMap<>();
        List<ResolvedMedia.VideoTrack> videos = new ArrayList<>();
        List<ResolvedMedia.AudioTrack> allAudio = new ArrayList<>();
        String[] lines = playlist.split("\\R");
        for (int i = 0; i < lines.length && videos.size() < MAX_VARIANTS; i++) {
            String line = lines[i].strip();
            if (line.startsWith("#EXT-X-MEDIA:")) {
                Map<String, String> attributes = attributes(line);
                if ("AUDIO".equals(attributes.get("TYPE")) && attributes.containsKey("URI")) {
                    ResolvedMedia.AudioTrack track = new ResolvedMedia.AudioTrack(resolve(base, attributes.get("URI")), "",
                            0, attributes.getOrDefault("LANGUAGE", ""), "YES".equals(attributes.get("DEFAULT")), "hls");
                    audioGroups.computeIfAbsent(attributes.getOrDefault("GROUP-ID", ""), g -> new ArrayList<>()).add(track);
                    allAudio.add(track);
                }
            } else if (line.startsWith("#EXT-X-STREAM-INF:")) {
                Map<String, String> attributes = attributes(line);
                String uri = nextUri(lines, i);
                if (uri == null) {
                    continue;
                }
                int width = 0;
                int height = 0;
                String resolution = attributes.getOrDefault("RESOLUTION", "");
                int x = resolution.indexOf('x');
                if (x > 0) {
                    width = parseInt(resolution.substring(0, x));
                    height = parseInt(resolution.substring(x + 1));
                }
                boolean separateAudio = attributes.containsKey("AUDIO") && audioGroups.containsKey(attributes.get("AUDIO"));
                videos.add(new ResolvedMedia.VideoTrack(resolve(base, uri), width, height,
                        parseDouble(attributes.getOrDefault("FRAME-RATE", "0")), codecFamily(attributes.getOrDefault("CODECS", "")),
                        parseLong(attributes.getOrDefault("BANDWIDTH", "0")), !separateAudio, "hls"));
            }
        }
        return new ResolvedMedia(platform, title, 0, false, videos, allAudio, headers, 0);
    }

    /** Maps RFC 6381 codec strings ({@code avc1.64001f,mp4a.40.2}) to a family name. */
    static String codecFamily(String codecs) {
        String lower = codecs.toLowerCase(Locale.ROOT);
        if (lower.contains("avc1") || lower.contains("avc3")) {
            return "h264";
        }
        if (lower.contains("hvc1") || lower.contains("hev1")) {
            return "hevc";
        }
        if (lower.contains("vp09") || lower.contains("vp9")) {
            return "vp9";
        }
        if (lower.contains("av01")) {
            return "av1";
        }
        return "";
    }

    private static String nextUri(String[] lines, int from) {
        for (int j = from + 1; j < lines.length; j++) {
            String candidate = lines[j].strip();
            if (!candidate.isEmpty() && !candidate.startsWith("#")) {
                return candidate;
            }
            if (candidate.startsWith("#EXT-X-STREAM-INF")) {
                return null;
            }
        }
        return null;
    }

    private static Map<String, String> attributes(String line) {
        Map<String, String> result = new HashMap<>();
        Matcher matcher = ATTRIBUTE.matcher(line.substring(line.indexOf(':') + 1));
        while (matcher.find()) {
            String value = matcher.group(2);
            if (value.length() >= 2 && value.startsWith("\"") && value.endsWith("\"")) {
                value = value.substring(1, value.length() - 1);
            }
            result.put(matcher.group(1), value);
        }
        return result;
    }

    private static String resolve(URI base, String uri) {
        return base.resolve(uri.strip()).toString();
    }

    private static int parseInt(String value) {
        try {
            return Integer.parseInt(value.strip());
        } catch (NumberFormatException e) {
            return 0;
        }
    }

    private static long parseLong(String value) {
        try {
            return Long.parseLong(value.strip());
        } catch (NumberFormatException e) {
            return 0;
        }
    }

    private static double parseDouble(String value) {
        try {
            return Double.parseDouble(value.strip());
        } catch (NumberFormatException e) {
            return 0;
        }
    }
}
