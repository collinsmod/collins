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
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.sawiq.collins.client.media.MediaException;
import org.sawiq.collins.client.resolve.HttpFetcher;
import org.sawiq.collins.client.resolve.MediaResolver;
import org.sawiq.collins.client.resolve.ResolvedMedia;

/**
 * Video files shared from cloud storage: Yandex Disk, Dropbox and Google Drive. Each page link is turned into the
 * file's direct download URL, which the engine then streams like any other file.
 */
public final class ShareLinkResolver implements MediaResolver {

    private static final Pattern DRIVE_FILE = Pattern.compile("/file/d/([A-Za-z0-9_-]{10,})");
    private static final Pattern DRIVE_ID_PARAM = Pattern.compile("(?:^|&)id=([A-Za-z0-9_-]{10,})");

    private enum Service {
        YANDEX, DROPBOX, GOOGLE_DRIVE
    }

    @Override
    public String platform() {
        return "share";
    }

    @Override
    public boolean canResolve(URI uri) {
        return service(uri).isPresent();
    }

    private static Optional<Service> service(URI uri) {
        String host = uri.getHost() == null ? "" : uri.getHost().toLowerCase(Locale.ROOT);
        if (host.equals("yadi.sk") || host.matches("disk(\\.360)?\\.yandex\\.[a-z.]+")) {
            return Optional.of(Service.YANDEX);
        }
        if (host.equals("dropbox.com") || host.equals("www.dropbox.com")) {
            return Optional.of(Service.DROPBOX);
        }
        if (host.equals("drive.google.com") && driveFileId(uri).isPresent()) {
            return Optional.of(Service.GOOGLE_DRIVE);
        }
        return Optional.empty();
    }

    @Override
    public ResolvedMedia resolve(URI uri, HttpFetcher http) throws MediaException {
        return switch (service(uri).orElseThrow(() -> new MediaException("Not a supported share link"))) {
            case YANDEX -> resolveYandex(uri, http);
            case DROPBOX -> ResolvedMedia.single(platform(), dropboxDirect(uri), fileName(uri));
            case GOOGLE_DRIVE -> ResolvedMedia.single(platform(), driveDirect(driveFileId(uri).orElseThrow()), "Google Drive");
        };
    }

    /** The public resource API hands out a short-lived direct link for a shared file. */
    private ResolvedMedia resolveYandex(URI uri, HttpFetcher http) throws MediaException {
        String key = URLEncoder.encode(uri.toString(), StandardCharsets.UTF_8);
        JsonObject answer;
        try {
            HttpFetcher.Response response = http.fetch(HttpFetcher.Request.get(
                    "https://cloud-api.yandex.net/v1/disk/public/resources/download?public_key=" + key, Map.of()));
            if (response.status() == 404) {
                throw new MediaException("This Yandex Disk file does not exist or is no longer shared");
            }
            if (!response.isSuccess()) {
                throw new MediaException("Yandex Disk answered HTTP " + response.status());
            }
            answer = JsonParser.parseString(response.body()).getAsJsonObject();
        } catch (IOException e) {
            throw new MediaException("Yandex Disk did not answer: " + e.getMessage(), e);
        } catch (JsonParseException | IllegalStateException e) {
            throw new MediaException("Unexpected answer from Yandex Disk", e);
        }
        JsonElement href = answer.get("href");
        if (href == null || !href.isJsonPrimitive() || href.getAsString().isEmpty()) {
            throw new MediaException("Yandex Disk gave no download link; folders cannot be played");
        }
        String direct = href.getAsString();
        return ResolvedMedia.single(platform(), direct, fileName(URI.create(direct)));
    }

    /** {@code dl.dropboxusercontent.com} serves the raw file for the same path and query, without the page. */
    static String dropboxDirect(URI uri) {
        String query = uri.getRawQuery() == null ? "" : stripParam(uri.getRawQuery(), "dl");
        return "https://dl.dropboxusercontent.com" + uri.getRawPath() + (query.isEmpty() ? "" : "?" + query);
    }

    /** {@code confirm=t} skips the "cannot scan for viruses" page Drive shows for large files. */
    static String driveDirect(String id) {
        return "https://drive.usercontent.google.com/download?id=" + id + "&export=download&confirm=t";
    }

    static Optional<String> driveFileId(URI uri) {
        Matcher path = DRIVE_FILE.matcher(uri.getRawPath() == null ? "" : uri.getRawPath());
        if (path.find()) {
            return Optional.of(path.group(1));
        }
        Matcher param = DRIVE_ID_PARAM.matcher(uri.getRawQuery() == null ? "" : uri.getRawQuery());
        return param.find() ? Optional.of(param.group(1)) : Optional.empty();
    }

    private static String stripParam(String query, String name) {
        StringBuilder kept = new StringBuilder();
        for (String part : query.split("&")) {
            if (part.isEmpty() || part.equals(name) || part.startsWith(name + "=")) {
                continue;
            }
            kept.append(kept.isEmpty() ? "" : "&").append(part);
        }
        return kept.toString();
    }

    private static String fileName(URI uri) {
        String path = uri.getPath() == null ? "" : uri.getPath();
        return path.substring(path.lastIndexOf('/') + 1);
    }
}
