package org.sawiq.collins.client.resolve.platform;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import com.google.gson.JsonParser;
import java.io.IOException;
import java.net.URI;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.sawiq.collins.client.media.MediaException;
import org.sawiq.collins.client.resolve.HlsResolution;
import org.sawiq.collins.client.resolve.HttpFetcher;
import org.sawiq.collins.client.resolve.MediaResolver;
import org.sawiq.collins.client.resolve.ResolvedMedia;

/**
 * VK Video ({@code vk.com/video…}, {@code vkvideo.ru}, clips and embeds).
 *
 * <p>Uses the same {@code al_video.php?act=show} call the VK web player makes. Public videos come with an HLS
 * master playlist (adaptive) and progressive MP4 links per height; HLS is preferred, MP4 is the fallback.
 * Private videos and ones that need a login fail with a clear message.
 */
public final class VkResolver implements MediaResolver {

    private static final Pattern ID = Pattern.compile("(?:video|clip|z=video)(-?\\d+_\\d+)");
    private static final Pattern EMBED = Pattern.compile("[?&]oid=(-?\\d+)&(?:.*&)?id=(\\d+)");
    private static final int[] HEIGHTS = {2160, 1440, 1080, 720, 480, 360, 240, 144};

    @Override
    public String platform() {
        return "vk";
    }

    @Override
    public boolean canResolve(URI uri) {
        String host = uri.getHost() == null ? "" : uri.getHost().toLowerCase(Locale.ROOT);
        return (host.equals("vk.com") || host.endsWith(".vk.com") || host.equals("vkvideo.ru") || host.endsWith(".vkvideo.ru"))
                && videoId(uri).isPresent();
    }

    static Optional<String> videoId(URI uri) {
        String text = uri.toString();
        Matcher embed = EMBED.matcher(text);
        if (text.contains("video_ext.php") && embed.find()) {
            return Optional.of(embed.group(1) + "_" + embed.group(2));
        }
        Matcher matcher = ID.matcher(text);
        return matcher.find() ? Optional.of(matcher.group(1)) : Optional.empty();
    }

    @Override
    public ResolvedMedia resolve(URI uri, HttpFetcher http) throws MediaException {
        String id = videoId(uri).orElseThrow(() -> new MediaException("Not a VK video link"));
        Map<String, String> headers = Map.of(
                "X-Requested-With", "XMLHttpRequest",
                "Referer", "https://vk.com/video" + id,
                "Content-Type", "application/x-www-form-urlencoded");
        HttpFetcher.Response response;
        try {
            response = http.fetch(HttpFetcher.Request.post("https://vk.com/al_video.php?act=show", headers,
                    "act=show&al=1&video=" + id));
        } catch (IOException e) {
            throw new MediaException("VK did not answer: " + e.getMessage(), e);
        }
        if (!response.isSuccess()) {
            throw new MediaException("VK answered HTTP " + response.status());
        }
        JsonObject params = playerParams(response.body())
                .orElseThrow(() -> new MediaException("This VK video is private, removed or needs a login"));
        return fromParams(params, http);
    }

    /** Finds {@code player.params[0]} in the al_video payload. */
    static Optional<JsonObject> playerParams(String body) {
        try {
            JsonElement root = JsonParser.parseString(body);
            JsonArray payload = root.getAsJsonObject().getAsJsonArray("payload").get(1).getAsJsonArray();
            for (JsonElement element : payload) {
                if (element.isJsonObject() && element.getAsJsonObject().has("player")) {
                    JsonArray params = element.getAsJsonObject().getAsJsonObject("player").getAsJsonArray("params");
                    if (!params.isEmpty() && params.get(0).isJsonObject()) {
                        return Optional.of(params.get(0).getAsJsonObject());
                    }
                }
            }
        } catch (JsonParseException | IllegalStateException | IndexOutOfBoundsException | NullPointerException
                 | ClassCastException e) {
            return Optional.empty();
        }
        return Optional.empty();
    }

    private ResolvedMedia fromParams(JsonObject params, HttpFetcher http) throws MediaException {
        String title = string(params, "md_title");
        long durationMs = params.has("duration") ? params.get("duration").getAsLong() * 1000 : 0;
        Map<String, String> cdnHeaders = Map.of("Referer", "https://vk.com/", "Origin", "https://vk.com");
        for (String key : List.of("hls", "hls_ondemand")) {
            String hls = string(params, key);
            if (!hls.isEmpty()) {
                try {
                    ResolvedMedia adaptive = HlsResolution.resolve(platform(), hls, title, cdnHeaders, http);
                    return new ResolvedMedia(platform(), title, durationMs, adaptive.live(), adaptive.videos(), adaptive.audios(),
                            cdnHeaders, 0);
                } catch (MediaException e) {
                    // Fall through to the progressive links.
                }
            }
        }
        List<ResolvedMedia.VideoTrack> progressive = new ArrayList<>();
        for (int height : HEIGHTS) {
            String url = string(params, "url" + height);
            if (!url.isEmpty()) {
                progressive.add(new ResolvedMedia.VideoTrack(url, 0, height, 0, "h264", 0, true, ""));
            }
        }
        if (progressive.isEmpty()) {
            throw new MediaException("VK returned no playable stream for this video");
        }
        return new ResolvedMedia(platform(), title, durationMs, false, progressive, List.of(), cdnHeaders, 0);
    }

    private static String string(JsonObject object, String key) {
        JsonElement value = object.get(key);
        return value != null && value.isJsonPrimitive() ? value.getAsString() : "";
    }
}
