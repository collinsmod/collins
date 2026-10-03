package org.sawiq.collins.paper;

import java.io.File;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.bukkit.Bukkit;
import org.bukkit.World;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.sawiq.collins.domain.access.Actor;
import org.sawiq.collins.domain.media.MediaRef;
import org.sawiq.collins.domain.media.MediaUrlPolicy;
import org.sawiq.collins.domain.playback.Playlist;
import org.sawiq.collins.domain.screen.BlockPos;
import org.sawiq.collins.domain.screen.Facing;
import org.sawiq.collins.domain.screen.Screen;
import org.sawiq.collins.domain.screen.ScreenBounds;
import org.sawiq.collins.server.platform.ServerLog;

/**
 * Reads the Collins 1.x {@code screens.yml} and {@code playlists.yml} so an upgrade keeps every screen.
 *
 * <p>v1 stored only the flat axis, not which side the picture faced, so imported screens face south, east or
 * up; an admin can recreate a screen that ended up facing the wall. Entries that no longer pass validation are
 * skipped with a warning instead of failing the whole import.
 */
final class LegacyV1Importer {

    private static final int AXIS_XY = 0;
    private static final int AXIS_XZ = 1;

    private final File dataFolder;
    private final ServerLog log;

    LegacyV1Importer(File dataFolder, ServerLog log) {
        this.dataFolder = dataFolder;
        this.log = log;
    }

    List<Screen> read(long nowMs) {
        File screensFile = new File(dataFolder, "screens.yml");
        if (!screensFile.isFile()) {
            return List.of();
        }
        Map<String, Playlist> playlists = readPlaylists(new File(dataFolder, "playlists.yml"));
        YamlConfiguration yaml = YamlConfiguration.loadConfiguration(screensFile);
        ConfigurationSection section = yaml.getConfigurationSection("screens");
        if (section == null) {
            return List.of();
        }
        MediaUrlPolicy policy = new MediaUrlPolicy(false);
        List<Screen> screens = new ArrayList<>();
        java.util.Set<String> usedNames = new java.util.HashSet<>();
        for (String key : section.getKeys(false)) {
            ConfigurationSection s = section.getConfigurationSection(key);
            if (s == null) {
                continue;
            }
            try {
                Screen screen = convert(s, playlists, policy, nowMs);
                String unique = screen.name();
                for (int n = 2; !usedNames.add(unique.toLowerCase(Locale.ROOT)); n++) {
                    String suffix = "-" + n;
                    unique = screen.name().substring(0, Math.min(screen.name().length(), Screen.MAX_NAME_LENGTH - suffix.length())) + suffix;
                }
                screens.add(screen.withName(unique));
            } catch (IllegalArgumentException e) {
                log.warn("Skipping v1 screen '" + s.getString("name", key) + "': " + e.getMessage());
            }
        }
        return screens;
    }

    private Screen convert(ConfigurationSection s, Map<String, Playlist> playlists, MediaUrlPolicy policy, long nowMs) {
        String name = sanitizeName(s.getString("name", "screen"));
        World world = Bukkit.getWorld(s.getString("world", "world"));
        String dimension = world == null ? "minecraft:overworld" : PaperWorlds.dimensionOf(world);
        BlockPos a = new BlockPos(s.getInt("x1"), s.getInt("y1"), s.getInt("z1"));
        BlockPos b = new BlockPos(s.getInt("x2"), s.getInt("y2"), s.getInt("z2"));
        int axis = s.getInt("axis", AXIS_XY);
        Facing facing = axis == AXIS_XY ? Facing.SOUTH : axis == AXIS_XZ ? Facing.UP : Facing.EAST;
        Screen screen = Screen.create(name, Actor.CONSOLE_ID, dimension, ScreenBounds.of(a, b, facing), nowMs);
        String url = s.getString("mp4Url", "");
        if (url != null && policy.check(url) instanceof MediaUrlPolicy.Accepted) {
            screen = screen.withMedia(MediaRef.of(url.strip()));
            if (s.getBoolean("playing", false)) {
                screen = screen.withTimeline(screen.timeline().restart(nowMs, false));
            }
        }
        screen = screen.withTimeline(screen.timeline().withLoop(s.getBoolean("loop", false), nowMs))
                .withSettings(screen.settings().withVolume((float) s.getDouble("volume", 1.0))
                        .withMaxVideoHeight(Math.max(0, s.getInt("youtubeQuality", 0))));
        Playlist playlist = playlists.get(name.toLowerCase(Locale.ROOT));
        return playlist == null ? screen : screen.withPlaylist(playlist);
    }

    private Map<String, Playlist> readPlaylists(File file) {
        Map<String, Playlist> result = new HashMap<>();
        if (!file.isFile()) {
            return result;
        }
        YamlConfiguration yaml = YamlConfiguration.loadConfiguration(file);
        MediaUrlPolicy policy = new MediaUrlPolicy(false);
        for (String screenName : yaml.getKeys(false)) {
            ConfigurationSection section = yaml.getConfigurationSection(screenName);
            if (section == null) {
                continue;
            }
            List<MediaRef> entries = new ArrayList<>();
            for (Object raw : section.getList("entries", List.of())) {
                String url = raw instanceof Map<?, ?> map ? String.valueOf(map.get("url")) : String.valueOf(raw);
                String title = raw instanceof Map<?, ?> map && map.get("title") != null ? String.valueOf(map.get("title")) : "";
                if (policy.check(url) instanceof MediaUrlPolicy.Accepted && entries.size() < Playlist.MAX_ENTRIES) {
                    entries.add(new MediaRef(url.strip(), title));
                }
            }
            result.put(screenName.toLowerCase(Locale.ROOT), new Playlist(entries, -1, section.getBoolean("loop", true), true));
        }
        return result;
    }

    private static String sanitizeName(String raw) {
        String cleaned = raw.replace("§", "").strip();
        if (cleaned.length() > Screen.MAX_NAME_LENGTH) {
            cleaned = cleaned.substring(0, Screen.MAX_NAME_LENGTH).strip();
        }
        return cleaned.isEmpty() ? "screen" : cleaned;
    }
}
