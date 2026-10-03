package org.sawiq.collins.server.config;

import java.io.IOException;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import java.util.Properties;
import org.sawiq.collins.server.storage.AtomicFiles;

/**
 * Reads {@link ServerRules} from a commented {@code .properties} file, creating it with defaults on first start.
 * Missing or malformed values fall back to their defaults so a typo never stops the server.
 */
public final class ServerConfigFile {

    private static final String TEMPLATE = """
            # Collins server settings. Changes apply after /collins reload.

            # Accept http:// links in addition to https://. Off by default: plain http can be tampered with.
            allow-plain-http=false

            # Comma-separated domains media links must come from, for example: youtube.com,vkvideo.ru,rutube.ru
            # Subdomains match too. Empty means any public site.
            domain-allowlist=

            # Largest width or height of a screen in blocks (1-64).
            max-screen-side=32

            # Screens one player may own. Admins with collins.admin.bypass are exempt.
            max-screens-per-player=8

            # Quality cap sent to clients, in pixels of video height (for example 720). 0 = no cap.
            max-video-height=0

            # How far a player may stand from a screen to open its editor, in blocks.
            editor-reach=48

            # Editor actions one player may perform per ten seconds.
            actions-per-10s=30
            """;

    private ServerConfigFile() {
    }

    public static ServerRules load(Path file) throws IOException {
        if (!Files.exists(file)) {
            AtomicFiles.writeString(file, TEMPLATE);
        }
        Properties properties = new Properties();
        try (Reader reader = Files.newBufferedReader(file, StandardCharsets.UTF_8)) {
            properties.load(reader);
        }
        ServerRules d = ServerRules.DEFAULTS;
        return new ServerRules(
                bool(properties, "allow-plain-http", d.allowPlainHttp()),
                list(properties, "domain-allowlist"),
                integer(properties, "max-screen-side", d.maxScreenSideBlocks()),
                integer(properties, "max-screens-per-player", d.maxScreensPerPlayer()),
                integer(properties, "max-video-height", d.maxVideoHeight()),
                integer(properties, "editor-reach", d.editorReachBlocks()),
                integer(properties, "actions-per-10s", d.actionsPerTenSeconds()));
    }

    private static boolean bool(Properties properties, String key, boolean fallback) {
        String value = properties.getProperty(key, "").strip();
        return value.isEmpty() ? fallback : Boolean.parseBoolean(value);
    }

    private static int integer(Properties properties, String key, int fallback) {
        try {
            return Integer.parseInt(properties.getProperty(key, "").strip());
        } catch (NumberFormatException e) {
            return fallback;
        }
    }

    private static List<String> list(Properties properties, String key) {
        return Arrays.stream(properties.getProperty(key, "").split(",")).map(String::strip).filter(s -> !s.isEmpty()).toList();
    }
}
