package org.sawiq.collins.client.resolve.platform;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.net.URI;
import org.junit.jupiter.api.Test;
import org.sawiq.collins.client.media.MediaException;
import org.sawiq.collins.client.resolve.HttpFetcher;

class ShareLinkResolverTest {

    private final ShareLinkResolver resolver = new ShareLinkResolver();

    @Test
    void recognisesShareHosts() {
        assertTrue(resolver.canResolve(URI.create("https://disk.yandex.ru/i/AbCdEf123")));
        assertTrue(resolver.canResolve(URI.create("https://disk.360.yandex.ru/d/xyz")));
        assertTrue(resolver.canResolve(URI.create("https://yadi.sk/i/xyz")));
        assertTrue(resolver.canResolve(URI.create("https://www.dropbox.com/scl/fi/abc/film.mp4?rlkey=k&dl=0")));
        assertTrue(resolver.canResolve(URI.create("https://drive.google.com/file/d/1AbCdEfGhIjKlMn/view?usp=sharing")));
        assertFalse(resolver.canResolve(URI.create("https://drive.google.com/drive/folders/1AbCdEfGhIjKlMn")));
        assertFalse(resolver.canResolve(URI.create("https://example.com/film.mp4")));
    }

    @Test
    void dropboxLinkPointsToTheRawFile() {
        assertEquals("https://dl.dropboxusercontent.com/scl/fi/abc/film.mp4?rlkey=k",
                ShareLinkResolver.dropboxDirect(URI.create("https://www.dropbox.com/scl/fi/abc/film.mp4?rlkey=k&dl=0")));
        assertEquals("https://dl.dropboxusercontent.com/s/abc/film.mp4",
                ShareLinkResolver.dropboxDirect(URI.create("https://www.dropbox.com/s/abc/film.mp4?dl=0")));
    }

    @Test
    void driveIdComesFromPathOrQuery() {
        assertEquals("1AbCdEfGhIjKlMn", ShareLinkResolver.driveFileId(
                URI.create("https://drive.google.com/file/d/1AbCdEfGhIjKlMn/view")).orElseThrow());
        assertEquals("1AbCdEfGhIjKlMn", ShareLinkResolver.driveFileId(
                URI.create("https://drive.google.com/open?id=1AbCdEfGhIjKlMn")).orElseThrow());
    }

    @Test
    void yandexAnswerGivesTheDownloadLink() throws Exception {
        HttpFetcher http = request -> {
            assertTrue(request.url().contains("public_key=https%3A%2F%2Fdisk.yandex.ru%2Fi%2FAbC"));
            return new HttpFetcher.Response(200, request.url(),
                    "{\"href\":\"https://downloader.disk.yandex.ru/disk/abc/film.mp4?x=1\",\"method\":\"GET\"}");
        };

        var media = resolver.resolve(URI.create("https://disk.yandex.ru/i/AbC"), http);

        assertEquals("https://downloader.disk.yandex.ru/disk/abc/film.mp4?x=1", media.videos().getFirst().url());
        assertEquals("film.mp4", media.title());
    }

    @Test
    void missingYandexFileIsAClearError() {
        HttpFetcher http = request -> new HttpFetcher.Response(404, request.url(),
                "{\"error\":\"NotFoundError\",\"description\":\"Not Found\"}");

        MediaException error = assertThrows(MediaException.class,
                () -> resolver.resolve(URI.create("https://disk.yandex.ru/i/gone"), http));
        assertTrue(error.getMessage().contains("no longer shared"));
    }
}
