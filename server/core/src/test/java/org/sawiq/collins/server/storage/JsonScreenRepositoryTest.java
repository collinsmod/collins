package org.sawiq.collins.server.storage;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.sawiq.collins.domain.media.MediaRef;
import org.sawiq.collins.domain.playback.PlaybackMode;
import org.sawiq.collins.domain.playback.Playlist;
import org.sawiq.collins.domain.playback.Timeline;
import org.sawiq.collins.domain.screen.FitMode;
import org.sawiq.collins.domain.screen.Screen;
import org.sawiq.collins.domain.screen.ScreenSettings;
import org.sawiq.collins.server.TestActors;

class JsonScreenRepositoryTest {

    @TempDir
    Path dir;

    @Test
    void screensSurviveARoundTrip() throws IOException {
        JsonScreenRepository repository = new JsonScreenRepository(dir.resolve("screens.json"));
        Screen screen = Screen.create("Кинозал", UUID.randomUUID(), TestActors.OVERWORLD, TestActors.WALL, 5)
                .withMode(PlaybackMode.BROADCAST)
                .withMedia(new MediaRef("https://rutube.ru/video/0123456789abcdef0123456789abcdef/", "Фильм"))
                .withPlaylist(new Playlist(List.of(MediaRef.of("https://a.example/1.mp4")), 0, true, true))
                .withSettings(new ScreenSettings(0.5f, 20, 1.2f, FitMode.STRETCH, 1080))
                .withTimeline(new Timeline(10, 20, false, 30, true, 4))
                .nextRevision();

        repository.saveAll(List.of(screen));

        assertEquals(List.of(screen), repository.loadAll());
        assertTrue(Files.notExists(dir.resolve("screens.json.tmp")));
    }

    @Test
    void missingFileMeansNoScreens() throws IOException {
        assertEquals(List.of(), new JsonScreenRepository(dir.resolve("absent.json")).loadAll());
    }

    @Test
    void corruptFileIsReportedNotSwallowed() throws IOException {
        Path file = dir.resolve("screens.json");
        Files.writeString(file, "{\"format\":1,\"screens\":[{\"id\":");

        assertThrows(IOException.class, () -> new JsonScreenRepository(file).loadAll());
    }

    @Test
    void oneBrokenScreenDoesNotCostTheOthers() throws IOException {
        Path file = dir.resolve("screens.json");
        JsonScreenRepository repository = new JsonScreenRepository(file);
        Screen screen = Screen.create("Зал", UUID.randomUUID(), TestActors.OVERWORLD, TestActors.WALL, 5);
        repository.saveAll(List.of(screen));
        String text = Files.readString(file);
        Files.writeString(file, text.replace("\"screens\": [", "\"screens\": [{\"id\": \"nope\"},"));

        assertEquals(List.of(screen), repository.loadAll());
        assertEquals(1, repository.skippedOnLoad());
        try (var siblings = Files.list(dir)) {
            assertTrue(siblings.anyMatch(path -> path.getFileName().toString().startsWith("screens.json.broken-")));
        }
    }

    @Test
    void newerFormatIsRefused() throws IOException {
        Path file = dir.resolve("screens.json");
        Files.writeString(file, "{\"format\":99,\"screens\":[]}");

        assertThrows(IOException.class, () -> new JsonScreenRepository(file).loadAll());
    }
}
