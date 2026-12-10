package org.sawiq.collins.mc;

import java.io.IOException;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;
import java.util.Properties;
import org.sawiq.collins.client.media.MediaDescriptor;
import org.sawiq.collins.server.storage.AtomicFiles;

/**
 * Player settings in {@code config/collins/client.properties}. Only behaviour is configurable; the look is
 * fixed. Bad values fall back to defaults instead of failing.
 *
 * @param volume      Collins volume on top of Minecraft's master and jukebox sliders, 0–2
 * @param maxActive   screens decoded at once
 * @param maxDistance blocks beyond which screens stop decoding
 * @param maxHeight   quality cap in pixels, 0 for none
 * @param proxy       {@code socks5://host:port} or {@code http://host:port} for all Collins traffic, empty for direct
 * @param invites     whether chat invitations from other players are shown
 */
public record ClientConfig(boolean enabled, float volume, int maxActive, double maxDistance, int maxHeight,
                           MediaDescriptor.HardwareDecode hardwareDecode, String proxy, boolean invites) {

    public static final ClientConfig DEFAULTS =
            new ClientConfig(true, 1.0f, 3, 96, 1080, MediaDescriptor.HardwareDecode.AUTO, "", true);

    public ClientConfig {
        volume = Math.clamp(volume, 0f, 2f);
        maxActive = Math.clamp(maxActive, 0, 12);
        maxDistance = Math.clamp(maxDistance, 8, 512);
        maxHeight = Math.clamp(maxHeight, 0, 2160);
        proxy = proxy == null ? "" : proxy.strip();
    }

    public static ClientConfig load(Path file) {
        if (!Files.exists(file)) {
            ClientConfig defaults = DEFAULTS;
            defaults.save(file);
            return defaults;
        }
        Properties properties = new Properties();
        try (Reader reader = Files.newBufferedReader(file, StandardCharsets.UTF_8)) {
            properties.load(reader);
        } catch (IOException e) {
            return DEFAULTS;
        }
        ClientConfig d = DEFAULTS;
        return new ClientConfig(
                bool(properties, "enabled", d.enabled()),
                (float) number(properties, "volume", d.volume()),
                (int) number(properties, "max-active-screens", d.maxActive()),
                number(properties, "max-distance", d.maxDistance()),
                (int) number(properties, "max-video-height", d.maxHeight()),
                hardware(properties.getProperty("hardware-decode", "auto")),
                properties.getProperty("proxy", ""),
                bool(properties, "chat-invites", d.invites()));
    }

    public void save(Path file) {
        String text = """
                # Collins client settings.
                enabled=%s
                # Collins volume on top of Minecraft's master and jukebox sliders (0.0 - 2.0).
                volume=%s
                # Screens decoded at once; more screens cost more CPU and network.
                max-active-screens=%d
                # Screens farther than this (blocks) stop decoding.
                max-distance=%s
                # Quality cap in pixels of height (0 = no cap).
                max-video-height=%d
                # auto (hardware only where it pays off), always or never.
                hardware-decode=%s
                # Proxy for all Collins traffic, for example socks5://127.0.0.1:1080 (empty = direct).
                proxy=%s
                # Show "watch together" invitations other players post in chat.
                chat-invites=%s
                """.formatted(enabled, volume, maxActive, maxDistance, maxHeight,
                hardwareDecode.name().toLowerCase(Locale.ROOT), proxy, invites);
        try {
            // Written beside the file and renamed over it, so a crash mid-save keeps the old settings.
            AtomicFiles.writeString(file, text);
        } catch (IOException ignored) {
            // A read-only config folder only means settings are not persisted.
        }
    }

    public ClientConfig withEnabled(boolean value) {
        return new ClientConfig(value, volume, maxActive, maxDistance, maxHeight, hardwareDecode, proxy, invites);
    }

    public ClientConfig withVolume(float value) {
        return new ClientConfig(enabled, value, maxActive, maxDistance, maxHeight, hardwareDecode, proxy, invites);
    }

    public ClientConfig withMaxActive(int value) {
        return new ClientConfig(enabled, volume, value, maxDistance, maxHeight, hardwareDecode, proxy, invites);
    }

    public ClientConfig withMaxDistance(double value) {
        return new ClientConfig(enabled, volume, maxActive, value, maxHeight, hardwareDecode, proxy, invites);
    }

    public ClientConfig withMaxHeight(int value) {
        return new ClientConfig(enabled, volume, maxActive, maxDistance, value, hardwareDecode, proxy, invites);
    }

    public ClientConfig withHardwareDecode(MediaDescriptor.HardwareDecode value) {
        return new ClientConfig(enabled, volume, maxActive, maxDistance, maxHeight, value, proxy, invites);
    }

    public ClientConfig withProxy(String value) {
        return new ClientConfig(enabled, volume, maxActive, maxDistance, maxHeight, hardwareDecode, value, invites);
    }

    public ClientConfig withInvites(boolean value) {
        return new ClientConfig(enabled, volume, maxActive, maxDistance, maxHeight, hardwareDecode, proxy, value);
    }

    public MediaDescriptor.NetworkSettings network(boolean allowPlainHttp) {
        return new MediaDescriptor.NetworkSettings(proxy, allowPlainHttp, false);
    }

    private static boolean bool(Properties properties, String key, boolean fallback) {
        String value = properties.getProperty(key, "").strip();
        return value.isEmpty() ? fallback : Boolean.parseBoolean(value);
    }

    private static double number(Properties properties, String key, double fallback) {
        try {
            double value = Double.parseDouble(properties.getProperty(key, "").strip());
            return Double.isFinite(value) ? value : fallback;
        } catch (NumberFormatException e) {
            return fallback;
        }
    }

    private static MediaDescriptor.HardwareDecode hardware(String value) {
        try {
            return MediaDescriptor.HardwareDecode.valueOf(value.strip().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            return MediaDescriptor.HardwareDecode.AUTO;
        }
    }
}
