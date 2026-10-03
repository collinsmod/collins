package org.sawiq.collins.client.resolve.platform;

import com.google.gson.JsonArray;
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
 * RuTube videos, shorts and live streams through the player's {@code play/options} API, which returns an HLS
 * master playlist.
 */
public final class RuTubeResolver implements MediaResolver {

    private static final Pattern ID = Pattern.compile("/(?:(?:live/)?video(?:/private)?|(?:play/)?embed|shorts)/([0-9a-f]{32})");

    @Override
    public String platform() {
        return "rutube";
    }

    @Override
    public boolean canResolve(URI uri) {
        String host = uri.getHost() == null ? "" : uri.getHost().toLowerCase(Locale.ROOT);
        return (host.equals("rutube.ru") || host.endsWith(".rutube.ru")) && videoId(uri).isPresent();
    }

    static Optional<String> videoId(URI uri) {
        Matcher matcher = ID.matcher(uri.getPath() == null ? "" : uri.getPath());
        return matcher.find() ? Optional.of(matcher.group(1)) : Optional.empty();
    }

    @Override
    public ResolvedMedia resolve(URI uri, HttpFetcher http) throws MediaException {
        String id = videoId(uri).orElseThrow(() -> new MediaException("Not a RuTube video link"));
        Map<String, String> headers = Map.of("Referer", "https://rutube.ru/", "Origin", "https://rutube.ru");
        JsonObject options;
        try {
            HttpFetcher.Response response = http.fetch(HttpFetcher.Request.get(
                    "https://rutube.ru/api/play/options/" + id + "/?no_404=true&referer=https%3A%2F%2Frutube.ru", headers));
            if (!response.isSuccess()) {
                throw new MediaException("RuTube answered HTTP " + response.status());
            }
            options = JsonParser.parseString(response.body()).getAsJsonObject();
        } catch (IOException e) {
            throw new MediaException("RuTube did not answer: " + e.getMessage(), e);
        } catch (JsonParseException | IllegalStateException e) {
            throw new MediaException("Unexpected answer from RuTube", e);
        }
        String playlist = playlistUrl(options).orElseThrow(() -> new MediaException("This RuTube video is not available"));
        String title = options.has("title") && options.get("title").isJsonPrimitive() ? options.get("title").getAsString() : id;
        ResolvedMedia media = HlsResolution.resolve(platform(), playlist, title, headers, http);
        return new ResolvedMedia(platform(), title, 0, media.live(), media.videos(), media.audios(), headers, 0);
    }

    /** VOD playlists live under {@code video_balancer}, live ones under {@code live_streams.hls[0].url}. */
    static Optional<String> playlistUrl(JsonObject options) {
        JsonElement balancer = options.get("video_balancer");
        if (balancer != null && balancer.isJsonObject()) {
            for (String key : new String[] {"m3u8", "default"}) {
                JsonElement url = balancer.getAsJsonObject().get(key);
                if (url != null && url.isJsonPrimitive() && !url.getAsString().isEmpty()) {
                    return Optional.of(url.getAsString());
                }
            }
        }
        JsonElement live = options.get("live_streams");
        if (live != null && live.isJsonObject() && live.getAsJsonObject().get("hls") instanceof JsonArray hls && !hls.isEmpty()) {
            JsonElement url = hls.get(0).getAsJsonObject().get("url");
            if (url != null && url.isJsonPrimitive()) {
                return Optional.of(url.getAsString());
            }
        }
        return Optional.empty();
    }
}
