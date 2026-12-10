package org.sawiq.collins.server.storage;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import com.google.gson.JsonParser;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import org.sawiq.collins.domain.access.AccessLevel;
import org.sawiq.collins.domain.media.MediaRef;
import org.sawiq.collins.domain.playback.PlaybackMode;
import org.sawiq.collins.domain.playback.Playlist;
import org.sawiq.collins.domain.playback.Timeline;
import org.sawiq.collins.domain.screen.BlockPos;
import org.sawiq.collins.domain.screen.Facing;
import org.sawiq.collins.domain.screen.FitMode;
import org.sawiq.collins.domain.screen.Screen;
import org.sawiq.collins.domain.screen.ScreenBounds;
import org.sawiq.collins.domain.screen.ScreenId;
import org.sawiq.collins.domain.screen.ScreenSettings;

/**
 * Versioned JSON file with every screen.
 *
 * <p>The mapping is written out field by field instead of relying on reflection, so renaming a Java field can
 * never silently change the stored format. Enums are stored by name for readability.
 */
public final class JsonScreenRepository implements ScreenRepository {

    static final int FORMAT = 1;

    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create();

    private final Path file;
    private int skippedOnLoad;

    public JsonScreenRepository(Path file) {
        this.file = file;
    }

    public Path file() {
        return file;
    }

    /** How many screens the last {@link #loadAll()} could not read; the original file was set aside then. */
    public int skippedOnLoad() {
        return skippedOnLoad;
    }

    /**
     * Moves an unreadable file out of the way so the next save cannot overwrite it, and returns where it went.
     * Someone can still repair it by hand.
     */
    public Path setAside() throws IOException {
        Path broken = file.resolveSibling(file.getFileName() + ".broken-" + System.currentTimeMillis());
        Files.move(file, broken);
        return broken;
    }

    @Override
    public List<Screen> loadAll() throws IOException {
        if (!Files.exists(file)) {
            return List.of();
        }
        String text = Files.readString(file, StandardCharsets.UTF_8);
        try {
            JsonObject root = JsonParser.parseString(text).getAsJsonObject();
            int format = root.get("format").getAsInt();
            if (format > FORMAT) {
                throw new IOException(file + " was written by a newer Collins (format " + format + ")");
            }
            List<Screen> screens = new ArrayList<>();
            int skipped = 0;
            for (JsonElement element : root.getAsJsonArray("screens")) {
                try {
                    screens.add(readScreen(element.getAsJsonObject()));
                } catch (IllegalStateException | IllegalArgumentException | NullPointerException
                         | UnsupportedOperationException | IndexOutOfBoundsException e) {
                    skipped++;
                }
            }
            if (skipped > 0) {
                // The next save drops the broken entries, so keep the file as it was for a manual fix.
                Files.copy(file, file.resolveSibling(file.getFileName() + ".broken-" + System.currentTimeMillis()));
            }
            skippedOnLoad = skipped;
            return screens;
        } catch (JsonParseException | IllegalStateException | IllegalArgumentException | NullPointerException
                 | UnsupportedOperationException e) {
            throw new IOException("Corrupt screen file " + file + ": " + e.getMessage(), e);
        }
    }

    @Override
    public void saveAll(Collection<Screen> screens) throws IOException {
        JsonObject root = new JsonObject();
        root.addProperty("format", FORMAT);
        JsonArray array = new JsonArray();
        screens.stream()
                .sorted(java.util.Comparator.comparing(Screen::name, String.CASE_INSENSITIVE_ORDER))
                .forEach(screen -> array.add(writeScreen(screen)));
        root.add("screens", array);
        AtomicFiles.writeString(file, GSON.toJson(root) + System.lineSeparator());
    }

    private static JsonObject writeScreen(Screen screen) {
        JsonObject json = new JsonObject();
        json.addProperty("id", screen.id().toString());
        json.addProperty("revision", screen.revision());
        json.addProperty("name", screen.name());
        json.addProperty("owner", screen.owner().toString());
        json.addProperty("dimension", screen.dimension());
        JsonObject bounds = new JsonObject();
        bounds.add("min", writePos(screen.bounds().min()));
        bounds.add("max", writePos(screen.bounds().max()));
        bounds.addProperty("facing", screen.bounds().facing().name());
        json.add("bounds", bounds);
        json.addProperty("mode", screen.mode().name());
        json.addProperty("access", screen.access().name());
        json.add("media", writeMedia(screen.media()));
        JsonObject playlist = new JsonObject();
        JsonArray entries = new JsonArray();
        screen.playlist().entries().forEach(entry -> entries.add(writeMedia(entry)));
        playlist.add("entries", entries);
        playlist.addProperty("current", screen.playlist().currentIndex());
        playlist.addProperty("loop", screen.playlist().loop());
        playlist.addProperty("autoAdvance", screen.playlist().autoAdvance());
        json.add("playlist", playlist);
        ScreenSettings s = screen.settings();
        JsonObject settings = new JsonObject();
        settings.addProperty("volume", s.volume());
        settings.addProperty("hearRadius", s.hearRadius());
        settings.addProperty("brightness", s.brightness());
        settings.addProperty("fit", s.fit().name());
        settings.addProperty("maxVideoHeight", s.maxVideoHeight());
        json.add("settings", settings);
        Timeline t = screen.timeline();
        JsonObject timeline = new JsonObject();
        timeline.addProperty("positionMs", t.positionMs());
        timeline.addProperty("anchorMs", t.anchorMs());
        timeline.addProperty("paused", t.paused());
        timeline.addProperty("durationMs", t.durationMs());
        timeline.addProperty("loop", t.loop());
        timeline.addProperty("epoch", t.epoch());
        json.add("timeline", timeline);
        return json;
    }

    private static Screen readScreen(JsonObject json) {
        JsonObject bounds = json.getAsJsonObject("bounds");
        JsonObject playlistJson = json.getAsJsonObject("playlist");
        List<MediaRef> entries = new ArrayList<>();
        for (JsonElement entry : playlistJson.getAsJsonArray("entries")) {
            entries.add(readMedia(entry.getAsJsonObject()));
        }
        JsonObject s = json.getAsJsonObject("settings");
        JsonObject t = json.getAsJsonObject("timeline");
        return new Screen(
                ScreenId.parse(json.get("id").getAsString()),
                json.get("revision").getAsLong(),
                json.get("name").getAsString(),
                UUID.fromString(json.get("owner").getAsString()),
                json.get("dimension").getAsString(),
                ScreenBounds.of(readPos(bounds.getAsJsonArray("min")), readPos(bounds.getAsJsonArray("max")),
                        Facing.valueOf(bounds.get("facing").getAsString())),
                enumOr(PlaybackMode.class, json.get("mode").getAsString(), PlaybackMode.SYNCED),
                enumOr(AccessLevel.class, json.get("access").getAsString(), AccessLevel.OWNER),
                readMedia(json.getAsJsonObject("media")),
                new Playlist(entries, playlistJson.get("current").getAsInt(), playlistJson.get("loop").getAsBoolean(),
                        playlistJson.get("autoAdvance").getAsBoolean()),
                new ScreenSettings(s.get("volume").getAsFloat(), s.get("hearRadius").getAsInt(),
                        s.get("brightness").getAsFloat(), enumOr(FitMode.class, s.get("fit").getAsString(), FitMode.FIT),
                        s.get("maxVideoHeight").getAsInt()),
                new Timeline(t.get("positionMs").getAsLong(), t.get("anchorMs").getAsLong(), t.get("paused").getAsBoolean(),
                        t.get("durationMs").getAsLong(), t.get("loop").getAsBoolean(), t.get("epoch").getAsInt()));
    }

    private static JsonObject writeMedia(MediaRef media) {
        JsonObject json = new JsonObject();
        json.addProperty("url", media.url());
        json.addProperty("title", media.title());
        return json;
    }

    private static MediaRef readMedia(JsonObject json) {
        return new MediaRef(json.get("url").getAsString(), json.get("title").getAsString());
    }

    private static JsonArray writePos(BlockPos pos) {
        JsonArray array = new JsonArray();
        array.add(pos.x());
        array.add(pos.y());
        array.add(pos.z());
        return array;
    }

    private static BlockPos readPos(JsonArray array) {
        return new BlockPos(array.get(0).getAsInt(), array.get(1).getAsInt(), array.get(2).getAsInt());
    }

    private static <E extends Enum<E>> E enumOr(Class<E> type, String name, E fallback) {
        try {
            return Enum.valueOf(type, name.toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            return fallback;
        }
    }
}
