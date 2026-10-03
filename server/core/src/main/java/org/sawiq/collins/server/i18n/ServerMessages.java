package org.sawiq.collins.server.i18n;

import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.text.MessageFormat;
import java.util.Locale;
import java.util.Map;
import java.util.Properties;

/**
 * Server-side translations for command feedback and chat messages.
 *
 * <p>Collins clients localize protocol messages themselves; this is for console output, players without the
 * mod and command replies. Unknown keys fall back to English, then to the key itself.
 */
public final class ServerMessages {

    private static final Map<String, Properties> BUNDLES = Map.of(
            "en", load("en"),
            "ru", load("ru"));

    private ServerMessages() {
    }

    /** @param locale Minecraft-style locale such as {@code ru_ru} or {@code en_us} */
    public static String get(String locale, String key, Object... args) {
        String language = locale == null ? "en" : locale.toLowerCase(Locale.ROOT).split("[_-]")[0];
        String pattern = BUNDLES.getOrDefault(language, BUNDLES.get("en")).getProperty(key);
        if (pattern == null) {
            pattern = BUNDLES.get("en").getProperty(key, key);
        }
        return new MessageFormat(pattern, Locale.ROOT).format(args);
    }

    private static Properties load(String language) {
        String resource = "/collins/lang/server_" + language + ".properties";
        try (InputStream in = ServerMessages.class.getResourceAsStream(resource)) {
            if (in == null) {
                throw new IllegalStateException("Missing " + resource);
            }
            Properties properties = new Properties();
            properties.load(new InputStreamReader(in, StandardCharsets.UTF_8));
            return properties;
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
