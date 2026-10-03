package org.sawiq.collins.client.resolve;

import java.io.IOException;
import java.util.List;
import java.util.Map;
import org.sawiq.collins.client.media.MediaException;

/** Loads an HLS playlist URL and turns it into tracks; shared by the direct and platform resolvers. */
public final class HlsResolution {

    private static final int MAX_PLAYLIST_BYTES = 2 * 1024 * 1024;

    private HlsResolution() {
    }

    /** Reads an HLS playlist; a media playlist is played directly, a master one is split into variants. */
    public static ResolvedMedia resolve(String platform, String url, String title, Map<String, String> headers, HttpFetcher http)
            throws MediaException {
        HttpFetcher.Response response;
        try {
            response = http.fetch(HttpFetcher.Request.get(url, headers));
        } catch (IOException e) {
            throw new MediaException("Could not load the playlist: " + e.getMessage(), e);
        }
        if (!response.isSuccess()) {
            throw new MediaException("The playlist answered HTTP " + response.status());
        }
        if (response.body().length() > MAX_PLAYLIST_BYTES || !response.body().startsWith("#EXTM3U")) {
            throw new MediaException("Not an HLS playlist");
        }
        String base = response.finalUrl().isEmpty() ? url : response.finalUrl();
        if (!HlsMasterPlaylist.isMaster(response.body())) {
            return new ResolvedMedia(platform, title, 0, !response.body().contains("#EXT-X-ENDLIST"),
                    List.of(new ResolvedMedia.VideoTrack(base, 0, 0, 0, "", 0, true, "hls")), List.of(), headers, 0);
        }
        ResolvedMedia parsed = HlsMasterPlaylist.parse(platform, title, base, response.body(), headers);
        if (parsed.videos().isEmpty()) {
            throw new MediaException("The playlist has no video variants");
        }
        return parsed;
    }

}
