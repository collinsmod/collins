package org.sawiq.collins.client.resolve;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.sawiq.collins.client.media.MediaException;

class LocalFilesTest {

    @TempDir
    Path dir;

    @Test
    void typedPathsBecomeFileLinksAndBack() throws IOException {
        Path film = Files.createFile(dir.resolve("мой фильм.mp4"));

        String url = LocalFiles.fromInput("  \"" + film + "\" ");

        assertTrue(url.startsWith("file:"));
        assertEquals(film.toAbsolutePath().toString(), LocalFiles.shown(url));
    }

    @Test
    void linksAreLeftAlone() {
        assertEquals("https://example.com/a.mp4", LocalFiles.fromInput(" https://example.com/a.mp4 "));
        assertEquals("https://example.com/a.mp4", LocalFiles.shown("https://example.com/a.mp4"));
        assertFalse(LocalFiles.isFileUrl("https://example.com/file:a"));
    }

    @Test
    void resolvesToThePlainPathTheEngineReads() throws Exception {
        Path film = Files.createFile(dir.resolve("clip.webm"));

        ResolvedMedia media = LocalFiles.resolve(LocalFiles.urlOf(film));

        assertEquals(LocalFiles.PLATFORM, media.platform());
        assertEquals("file:" + film.toAbsolutePath(), media.videos().getFirst().url());
        assertEquals("clip.webm", media.title());
    }

    @Test
    void missingFilesFailToResolve() {
        assertThrows(MediaException.class, () -> LocalFiles.resolve(LocalFiles.urlOf(dir.resolve("gone.mp4"))));
    }

    @Test
    void onlyMediaFilesAreListed() {
        assertTrue(LocalFiles.isMedia(Path.of("a.MKV")));
        assertFalse(LocalFiles.isMedia(Path.of("notes.txt")));
        assertFalse(LocalFiles.isMedia(Path.of("mp4")));
    }
}
