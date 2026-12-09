package org.sawiq.collins.client.resolve.platform;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import com.google.gson.JsonParser;
import java.io.IOException;
import java.net.URI;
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
 * Vimeo videos through the embed player's config, which lists an HLS master playlist per CDN. Unlisted videos
 * carry their privacy hash in the link ({@code vimeo.com/<id>/<hash>} or {@code ?h=<hash>}).
 */
public final class VimeoResolver implements MediaResolver {

    private static final Pattern PAGE = Pattern.compile("^/(?:video/)?(\\d{5,})(?:/([0-9a-f]{6,}))?/?$");
    private static final Pattern HASH_PARAM = Pattern.compile("(?:^|&)h=([0-9a-f]{6,})");
    private static final Map<String, String> HEADERS = Map.of("Referer", "https://player.vimeo.com/");

    record VideoRef(String id, String hash) {
    }

    @Override
    public String platform() {
        return "vimeo";
    }

    @Override
    public boolean canResolve(URI uri) {
        String host = uri.getHost() == null ? "" : uri.getHost().toLowerCase(Locale.ROOT);
        boolean vimeo = host.equals("vimeo.com") || host.equals("www.vimeo.com") || host.equals("player.vimeo.com");
        return vimeo && videoRef(uri).isPresent();
    }

    static Optional<VideoRef> videoRef(URI uri) {
        Matcher page = PAGE.matcher(uri.getPath() == null ? "" : uri.getPath());
        if (!page.matches()) {
            return Optional.empty();
        }
        String hash = page.group(2);
        if (hash == null && uri.getRawQuery() != null) {
            Matcher param = HASH_PARAM.matcher(uri.getRawQuery());
            hash = param.find() ? param.group(1) : null;
        }
        return Optional.of(new VideoRef(page.group(1), hash));
    }

    @Override
    public ResolvedMedia resolve(URI uri, HttpFetcher http) throws MediaException {
        VideoRef ref = videoRef(uri).orElseThrow(() -> new MediaException("Not a Vimeo video link"));
        String url = "https://player.vimeo.com/video/" + ref.id() + "/config" + (ref.hash() == null ? "" : "?h=" + ref.hash());
        JsonObject config;
        try {
            HttpFetcher.Response response = http.fetch(HttpFetcher.Request.get(url, HEADERS));
            if (response.status() == 403 || response.status() == 404) {
                throw new MediaException("This Vimeo video is private or removed");
            }
            if (!response.isSuccess()) {
                throw new MediaException("Vimeo answered HTTP " + response.status());
            }
            config = JsonParser.parseString(response.body()).getAsJsonObject();
        } catch (IOException e) {
            throw new MediaException("Vimeo did not answer: " + e.getMessage(), e);
        } catch (JsonParseException | IllegalStateException e) {
            throw new MediaException("Unexpected answer from Vimeo", e);
        }
        String playlist = hlsUrl(config).orElseThrow(() -> new MediaException("Vimeo returned no playable stream for this video"));
        String title = text(config, "video", "title").orElse(ref.id());
        ResolvedMedia media = HlsResolution.resolve(platform(), playlist, title, HEADERS, http);
        rejectDrm(media, http);
        long durationMs = config.getAsJsonObject("video") != null && config.getAsJsonObject("video").has("duration")
                ? config.getAsJsonObject("video").get("duration").getAsLong() * 1000 : 0;
        return new ResolvedMedia(platform(), title, durationMs, media.live(), media.videos(), media.audios(), HEADERS, 0);
    }

    /** Many Vimeo videos are FairPlay/CENC encrypted for the web player; say so instead of failing to decode. */
    private static void rejectDrm(ResolvedMedia media, HttpFetcher http) throws MediaException {
        try {
            HttpFetcher.Response variant = http.fetch(HttpFetcher.Request.get(media.videos().getFirst().url(), HEADERS));
            if (variant.isSuccess() && isEncrypted(variant.body())) {
                throw new MediaException("Vimeo protects this video with DRM, which Collins does not play");
            }
        } catch (IOException e) {
            throw new MediaException("Vimeo did not answer: " + e.getMessage(), e);
        }
    }

    static boolean isEncrypted(String mediaPlaylist) {
        return mediaPlaylist.contains("METHOD=SAMPLE-AES") || mediaPlaylist.contains("skd://")
                || mediaPlaylist.contains("KEYFORMAT=\"urn:uuid:");
    }

    /** {@code request.files.hls.cdns[default_cdn].url}, or any CDN when the default is missing. */
    static Optional<String> hlsUrl(JsonObject config) {
        try {
            JsonObject hls = config.getAsJsonObject("request").getAsJsonObject("files").getAsJsonObject("hls");
            JsonObject cdns = hls.getAsJsonObject("cdns");
            String preferred = hls.has("default_cdn") ? hls.get("default_cdn").getAsString() : "";
            if (cdns.has(preferred)) {
                return Optional.of(cdns.getAsJsonObject(preferred).get("url").getAsString());
            }
            for (Map.Entry<String, JsonElement> cdn : cdns.entrySet()) {
                return Optional.of(cdn.getValue().getAsJsonObject().get("url").getAsString());
            }
        } catch (NullPointerException | IllegalStateException | ClassCastException e) {
            return Optional.empty();
        }
        return Optional.empty();
    }

    private static Optional<String> text(JsonObject root, String object, String field) {
        JsonObject inner = root.getAsJsonObject(object);
        return inner != null && inner.has(field) ? Optional.of(inner.get(field).getAsString()) : Optional.empty();
    }
}
