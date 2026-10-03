package org.sawiq.collins.client.media;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;

/**
 * Finds, verifies and loads the native media engine.
 *
 * <p>Natives ship inside the mod jar under {@code /natives/<platform>/} with a {@code manifest.txt} listing
 * {@code <sha256> <file>} lines in load order (FFmpeg libraries first in development builds, the engine last).
 * Files are extracted next to the game directory once and verified by hash every time, so a damaged or
 * swapped file is replaced instead of loaded. Nothing is ever downloaded.
 *
 * <p>Developers can point {@code -Dcollins.native.dir=<dir>} at a folder containing the same manifest.
 */
public final class NativeLibrary {

    private static final String MANIFEST = "manifest.txt";

    /** Outcome of loading; {@link #reason()} explains a failure for diagnostics. */
    public record Status(boolean loaded, String reason, String libavVersion) {
    }

    private static volatile Status status;

    private NativeLibrary() {
    }

    public static Status status() {
        Status current = status;
        return current == null ? new Status(false, "not loaded", "") : current;
    }

    /** Loads once; later calls return the first result. Safe to call from any thread. */
    public static synchronized Status load(Path cacheRoot) {
        if (status != null) {
            return status;
        }
        status = tryLoad(cacheRoot);
        return status;
    }

    private static Status tryLoad(Path cacheRoot) {
        String platform = platformKey();
        if (platform.isEmpty()) {
            return new Status(false, "unsupported platform " + System.getProperty("os.name") + "/" + System.getProperty("os.arch"), "");
        }
        try {
            List<Path> files = locate(platform, cacheRoot);
            for (Path file : files) {
                System.load(file.toAbsolutePath().toString());
            }
            int abi = NativeMedia.abiVersion();
            if (abi != NativeMedia.ABI_VERSION) {
                return new Status(false, "native ABI " + abi + " does not match " + NativeMedia.ABI_VERSION, "");
            }
            return new Status(true, "ok", MediaSession.libavVersion());
        } catch (IOException | UnsatisfiedLinkError | SecurityException e) {
            return new Status(false, e.getClass().getSimpleName() + ": " + e.getMessage(), "");
        }
    }

    private static List<Path> locate(String platform, Path cacheRoot) throws IOException {
        String override = System.getProperty("collins.native.dir");
        if (override != null && !override.isBlank()) {
            Path dir = Path.of(override);
            List<Path> files = new ArrayList<>();
            for (Entry entry : readManifest(Files.readString(dir.resolve(MANIFEST), StandardCharsets.UTF_8))) {
                files.add(dir.resolve(entry.file()));
            }
            return files;
        }
        String base = "/natives/" + platform + "/";
        String manifest;
        try (InputStream in = openBundled(base + MANIFEST)) {
            if (in == null) {
                throw new IOException("no natives bundled for " + platform);
            }
            manifest = new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
        Path target = cacheRoot.resolve(platform);
        Files.createDirectories(target);
        List<Path> files = new ArrayList<>();
        for (Entry entry : readManifest(manifest)) {
            Path file = target.resolve(entry.file());
            if (!Files.exists(file) || !entry.sha256().equals(sha256(file))) {
                extract(base + entry.file(), file, entry.sha256());
            }
            files.add(file);
        }
        return files;
    }

    private record Entry(String sha256, String file) {
    }

    private static List<Entry> readManifest(String text) throws IOException {
        List<Entry> entries = new ArrayList<>();
        for (String line : text.split("\\R")) {
            String trimmed = line.strip();
            if (trimmed.isEmpty() || trimmed.startsWith("#")) {
                continue;
            }
            String[] parts = trimmed.split("\\s+", 2);
            if (parts.length != 2 || parts[0].length() != 64 || parts[1].contains("/") || parts[1].contains("\\")
                    || parts[1].startsWith(".")) {
                throw new IOException("bad native manifest line: " + trimmed);
            }
            entries.add(new Entry(parts[0].toLowerCase(Locale.ROOT), parts[1]));
        }
        if (entries.isEmpty()) {
            throw new IOException("empty native manifest");
        }
        return entries;
    }

    /**
     * Opens a resource bundled with the mod. In a released jar it sits next to this class; in loader dev runs this
     * class may live in its own module that cannot see the mod's resources, so the context class loader is asked
     * as well.
     */
    private static InputStream openBundled(String absolutePath) {
        InputStream in = NativeLibrary.class.getResourceAsStream(absolutePath);
        ClassLoader context = Thread.currentThread().getContextClassLoader();
        if (in == null && context != null) {
            in = context.getResourceAsStream(absolutePath.substring(1));
        }
        return in;
    }

    private static void extract(String resource, Path file, String expectedSha256) throws IOException {
        Path temp = file.resolveSibling(file.getFileName() + ".tmp");
        try (InputStream in = openBundled(resource)) {
            if (in == null) {
                throw new IOException("missing bundled native " + resource);
            }
            Files.copy(in, temp, StandardCopyOption.REPLACE_EXISTING);
        }
        if (!expectedSha256.equals(sha256(temp))) {
            Files.deleteIfExists(temp);
            throw new IOException("bundled native " + resource + " does not match its checksum");
        }
        try {
            Files.move(temp, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } catch (AtomicMoveNotSupportedException e) {
            Files.move(temp, file, StandardCopyOption.REPLACE_EXISTING);
        }
    }

    static String sha256(Path file) throws IOException {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            try (InputStream in = Files.newInputStream(file)) {
                byte[] buffer = new byte[64 * 1024];
                int read;
                while ((read = in.read(buffer)) > 0) {
                    digest.update(buffer, 0, read);
                }
            }
            return HexFormat.of().formatHex(digest.digest());
        } catch (NoSuchAlgorithmException e) {
            throw new IOException("SHA-256 unavailable", e);
        }
    }

    /** {@code windows-x64}, {@code linux-arm64}, {@code macos-arm64}… or empty when unsupported. */
    public static String platformKey() {
        String os = System.getProperty("os.name", "").toLowerCase(Locale.ROOT);
        String arch = System.getProperty("os.arch", "").toLowerCase(Locale.ROOT);
        String osKey = os.contains("win") ? "windows" : os.contains("mac") ? "macos" : os.contains("linux") ? "linux" : "";
        String archKey = arch.equals("amd64") || arch.equals("x86_64") ? "x64"
                : arch.equals("aarch64") || arch.equals("arm64") ? "arm64" : "";
        return osKey.isEmpty() || archKey.isEmpty() ? "" : osKey + "-" + archKey;
    }
}
