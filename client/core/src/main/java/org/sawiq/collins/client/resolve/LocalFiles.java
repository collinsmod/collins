package org.sawiq.collins.client.resolve;

import java.net.URI;
import java.nio.file.FileSystemNotFoundException;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;
import org.sawiq.collins.client.media.MediaException;

/**
 * Videos from the player's own disk, for personal screens.
 *
 * <p>A screen stores such a video as a {@code file:///…} URI. The native engine gets {@code file:} plus the plain
 * path, and only when the screen is personal; links from a server never reach this code.
 */
public final class LocalFiles {

    public static final String PLATFORM = "file";

    /** Extensions shown in the file picker; the engine probes the content, so this only filters the list. */
    private static final Set<String> MEDIA_EXTENSIONS = Set.of("mp4", "m4v", "mkv", "webm", "mov", "avi", "wmv", "flv",
            "ts", "m2ts", "mpg", "mpeg", "ogv", "3gp", "mp3", "m4a", "aac", "ogg", "opus", "flac", "wav");
    private static final Pattern WINDOWS_PATH = Pattern.compile("^[A-Za-z]:[\\\\/].*");

    private LocalFiles() {
    }

    public static boolean isFileUrl(String url) {
        return url.regionMatches(true, 0, "file:", 0, 5);
    }

    public static String urlOf(Path file) {
        return file.toAbsolutePath().normalize().toUri().toString();
    }

    public static Optional<Path> pathOf(String url) {
        if (!isFileUrl(url)) {
            return Optional.empty();
        }
        try {
            return Optional.of(Path.of(URI.create(url)));
        } catch (IllegalArgumentException | FileSystemNotFoundException e) {
            return Optional.empty();
        }
    }

    /** A file URL as the player would write it (the plain path); any other link unchanged. */
    public static String shown(String url) {
        return pathOf(url).map(Path::toString).orElse(url);
    }

    /**
     * What the player typed into a personal screen's link field. A path, with or without the quotes Explorer's
     * "Copy as path" adds, becomes a file URL; anything else is returned as it was typed.
     */
    public static String fromInput(String text) {
        String value = text.strip();
        if (value.length() >= 2 && value.startsWith("\"") && value.endsWith("\"")) {
            value = value.substring(1, value.length() - 1).strip();
        }
        boolean looksLikePath = WINDOWS_PATH.matcher(value).matches() || value.startsWith("/");
        if (!looksLikePath) {
            return value;
        }
        try {
            return urlOf(Path.of(value));
        } catch (InvalidPathException e) {
            return value;
        }
    }

    public static boolean isMedia(Path file) {
        String name = file.getFileName() == null ? "" : file.getFileName().toString();
        int dot = name.lastIndexOf('.');
        return dot > 0 && MEDIA_EXTENSIONS.contains(name.substring(dot + 1).toLowerCase(Locale.ROOT));
    }

    /** One plain track pointing at the file; fails when the file is gone. */
    public static ResolvedMedia resolve(String url) throws MediaException {
        Path file = pathOf(url).orElseThrow(() -> new MediaException("Not a file link"));
        if (!Files.isRegularFile(file)) {
            throw new MediaException("File not found: " + file.getFileName());
        }
        return ResolvedMedia.single(PLATFORM, "file:" + file.toAbsolutePath(), file.getFileName().toString());
    }
}
