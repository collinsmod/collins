package org.sawiq.collins.client.resolve;

import java.net.URI;
import java.util.Locale;
import java.util.Map;
import org.sawiq.collins.client.media.MediaException;

/**
 * Plain media URLs: files are handed to the engine as they are; HLS master playlists are read so the quality
 * can be chosen here. This resolver accepts everything and therefore runs last.
 */
public final class DirectResolver implements MediaResolver {

    @Override
    public String platform() {
        return "direct";
    }

    @Override
    public boolean canResolve(URI uri) {
        return true;
    }

    @Override
    public ResolvedMedia resolve(URI uri, HttpFetcher http) throws MediaException {
        String url = uri.toString();
        if (!isPlaylist(uri)) {
            return ResolvedMedia.single(platform(), url, titleFromPath(uri));
        }
        return HlsResolution.resolve(platform(), url, titleFromPath(uri), Map.of(), http);
    }

    private static boolean isPlaylist(URI uri) {
        String path = uri.getPath() == null ? "" : uri.getPath().toLowerCase(Locale.ROOT);
        return path.endsWith(".m3u8") || path.endsWith(".m3u");
    }

    private static String titleFromPath(URI uri) {
        String path = uri.getPath() == null ? "" : uri.getPath();
        int slash = path.lastIndexOf('/');
        return slash >= 0 ? path.substring(slash + 1) : path;
    }
}
