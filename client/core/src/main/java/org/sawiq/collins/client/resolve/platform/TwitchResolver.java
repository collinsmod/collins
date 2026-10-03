package org.sawiq.collins.client.resolve.platform;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import com.google.gson.JsonParser;
import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ThreadLocalRandom;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.sawiq.collins.client.media.MediaException;
import org.sawiq.collins.client.resolve.HlsResolution;
import org.sawiq.collins.client.resolve.HttpFetcher;
import org.sawiq.collins.client.resolve.MediaResolver;
import org.sawiq.collins.client.resolve.ResolvedMedia;

/**
 * Twitch live channels and VODs through the web player's public GraphQL access token and the usher playlist.
 */
public final class TwitchResolver implements MediaResolver {

    /** The Twitch web player's public client id. */
    private static final String CLIENT_ID = "kimne78kx3ncx6brgo4mv6wki5h1ko";
    private static final Pattern VOD = Pattern.compile("/videos/(\\d+)");
    private static final Pattern CHANNEL = Pattern.compile("^/([A-Za-z0-9_]{3,25})/?$");
    private static final String QUERY = "query PlaybackAccessToken_Template($login: String!, $isLive: Boolean!, $vodID: ID!, "
            + "$isVod: Boolean!, $playerType: String!) { streamPlaybackAccessToken(channelName: $login, params: "
            + "{platform: \"web\", playerBackend: \"mediaplayer\", playerType: $playerType}) @include(if: $isLive) "
            + "{ value signature __typename } videoPlaybackAccessToken(id: $vodID, params: {platform: \"web\", "
            + "playerBackend: \"mediaplayer\", playerType: $playerType}) @include(if: $isVod) { value signature __typename } }";

    @Override
    public String platform() {
        return "twitch";
    }

    @Override
    public boolean canResolve(URI uri) {
        String host = uri.getHost() == null ? "" : uri.getHost().toLowerCase(Locale.ROOT);
        if (!(host.equals("twitch.tv") || host.equals("www.twitch.tv") || host.equals("m.twitch.tv"))) {
            return false;
        }
        String path = uri.getPath() == null ? "" : uri.getPath();
        return VOD.matcher(path).find() || CHANNEL.matcher(path).matches();
    }

    @Override
    public ResolvedMedia resolve(URI uri, HttpFetcher http) throws MediaException {
        String path = uri.getPath();
        Matcher vod = VOD.matcher(path);
        boolean isVod = vod.find();
        String target = isVod ? vod.group(1) : CHANNEL.matcher(path).replaceAll("$1").toLowerCase(Locale.ROOT);
        JsonObject token = accessToken(http, target, isVod);
        String query = "sig=" + encode(token.get("signature").getAsString())
                + "&token=" + encode(token.get("value").getAsString())
                + "&allow_source=true&allow_audio_only=true&playlist_include_framerate=true&player_backend=mediaplayer"
                + "&supported_codecs=avc1&p=" + ThreadLocalRandom.current().nextInt(1_000_000, 9_999_999);
        String playlist = isVod
                ? "https://usher.ttvnw.net/vod/" + target + ".m3u8?" + query
                : "https://usher.ttvnw.net/api/channel/hls/" + target + ".m3u8?" + query;
        Map<String, String> headers = Map.of("Referer", "https://www.twitch.tv/", "Origin", "https://www.twitch.tv");
        try {
            ResolvedMedia media = HlsResolution.resolve(platform(), playlist, target, headers, http);
            return new ResolvedMedia(platform(), target, 0, !isVod, media.videos(), media.audios(), headers,
                    System.currentTimeMillis() + 10 * 60_000);
        } catch (MediaException e) {
            throw new MediaException(isVod ? "This Twitch video is not available" : "The Twitch channel is offline", e);
        }
    }

    private static JsonObject accessToken(HttpFetcher http, String target, boolean isVod) throws MediaException {
        JsonObject variables = new JsonObject();
        variables.addProperty("isLive", !isVod);
        variables.addProperty("login", isVod ? "" : target);
        variables.addProperty("isVod", isVod);
        variables.addProperty("vodID", isVod ? target : "");
        variables.addProperty("playerType", "site");
        JsonObject body = new JsonObject();
        body.addProperty("operationName", "PlaybackAccessToken_Template");
        body.addProperty("query", QUERY);
        body.add("variables", variables);
        try {
            HttpFetcher.Response response = http.fetch(HttpFetcher.Request.post("https://gql.twitch.tv/gql",
                    Map.of("Client-ID", CLIENT_ID, "Content-Type", "text/plain;charset=UTF-8"), body.toString()));
            if (!response.isSuccess()) {
                throw new MediaException("Twitch answered HTTP " + response.status());
            }
            JsonElement data = JsonParser.parseString(response.body()).getAsJsonObject().get("data");
            JsonElement token = data.getAsJsonObject().get(isVod ? "videoPlaybackAccessToken" : "streamPlaybackAccessToken");
            if (token == null || token.isJsonNull()) {
                throw new MediaException(isVod ? "This Twitch video does not exist" : "This Twitch channel does not exist");
            }
            return token.getAsJsonObject();
        } catch (IOException e) {
            throw new MediaException("Twitch did not answer: " + e.getMessage(), e);
        } catch (JsonParseException | IllegalStateException | NullPointerException e) {
            throw new MediaException("Unexpected answer from Twitch", e);
        }
    }

    private static String encode(String value) {
        return URLEncoder.encode(value, StandardCharsets.UTF_8);
    }
}
