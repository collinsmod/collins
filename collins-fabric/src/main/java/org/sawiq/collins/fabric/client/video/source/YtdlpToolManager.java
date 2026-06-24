package org.sawiq.collins.fabric.client.video.source;

import org.sawiq.collins.fabric.client.video.screen.VideoPlayer;

import net.fabricmc.loader.api.FabricLoader;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/**
 * Manages yt-dlp and ffmpeg binary lifecycle: detection, download,
 * platform-specific resolution, and subprocess execution.
 * Extracted from {@link YouTubeResolver}.
 */
public final class YtdlpToolManager {

    private YtdlpToolManager() {
    }

    private static final boolean DEBUG = true;
    private static final long YTDLP_REFRESH_COOLDOWN_MS = 10L * 60L * 1000L;
    private static final Object TOOL_LOCK = new Object();

    /**
     * Live set of yt-dlp / ffmpeg subprocesses that {@link VideoPlayer#stop()}
     * may need to terminate. Without this, stopping a video mid-download
     * left the yt-dlp process running for up to 30 minutes (its waitFor
     * timeout) writing to the on-disk cache, holding native pipes, and
     * occasionally racing with a fresh playback session for the same
     * cache file. Membership is bounded by the number of in-flight
     * downloads, which is at most one per VideoPlayer instance.
     */
    private static final Set<Process> ACTIVE_DOWNLOAD_PROCESSES = ConcurrentHashMap.newKeySet();

    /**
     * Per-download cleanup hook keyed by the spawned yt-dlp process. Runs
     * AFTER the process is forcibly terminated to delete the partial cache
     * artifacts ({@code .part}, {@code .ytdl}, {@code .frag*}, the
     * not-yet-finalised {@code .mkv}/{@code .mp4}, etc.) the cancelled
     * download left on disk. Without this, hitting stop on a 2 GB video
     * mid-download left a 1.9 GB carcass in {@code collins-cache/} that
     * was only cleaned up the next time the same id was re-downloaded.
     */
    private static final java.util.Map<Process, Runnable> ACTIVE_DOWNLOAD_CLEANUPS = new ConcurrentHashMap<>();

    // ----- Cross-platform tool resolution --------------------------------
    // Resolved at class-init from os.name / os.arch so we pick the right
    // yt-dlp / ffmpeg binary on Windows, Linux (x64 + arm64) and macOS.
    // Without this every Linux server crashed with `error=13, Permission
    // denied` because we shipped only `yt-dlp.exe` and never set the
    // executable bit even when the user supplied a Linux binary manually.
    public enum Os { WINDOWS, LINUX, MACOS, OTHER }
    public enum Arch { X64, ARM64, OTHER }

    private static final Os HOST_OS = detectOs();
    private static final Arch HOST_ARCH = detectArch();
    private static final boolean POSIX = HOST_OS == Os.LINUX || HOST_OS == Os.MACOS;

    // ----- State volatiles -----
    private static volatile boolean ytdlpAvailable = false;
    private static volatile boolean ytdlpChecked = false;
    private static volatile boolean ytdlpDownloading = false;
    private static volatile int ytdlpDownloadProgress = 0;
    private static volatile boolean ffmpegAvailable = false;
    private static volatile boolean ffmpegChecked = false;
    private static volatile long lastYtdlpRefreshAttemptMs = 0L;

    public record ProcessResult(int exitCode, boolean timedOut, String output) {
    }

    // ==================== Process registry ====================

    /**
     * Forcibly terminates every yt-dlp / ffmpeg subprocess that is
     * currently downloading or probing a stream and removes the partial
     * artifacts each killed download left behind. Idempotent and safe to
     * call from any thread; called by {@link VideoPlayer#stop()} so a
     * user-initiated stop releases native resources immediately rather
     * than waiting for the in-flight download to complete.
     */
    public static void cancelActiveDownloads() {
        // Snapshot first; do NOT clear() here - each process removes itself
        // from the registry in its own finally block, which avoids a race
        // where a freshly-started download is wiped from the set before its
        // owning thread can track it.
        for (Process p : ACTIVE_DOWNLOAD_PROCESSES.toArray(new Process[0])) {
            Runnable cleanup = ACTIVE_DOWNLOAD_CLEANUPS.remove(p);
            try {
                p.destroyForcibly();
            } catch (Exception ignored) {
            }
            if (cleanup != null) {
                // Defer the on-disk cleanup until the OS has fully reaped
                // the child: on Windows yt-dlp / ffmpeg may still hold a
                // write handle to the partial file for a brief moment
                // after destroyForcibly() returns, and Files.delete will
                // throw AccessDeniedException in that window.
                p.onExit().thenRun(() -> {
                    try {
                        cleanup.run();
                    } catch (Exception ignored) {
                    }
                });
            }
        }
    }

    static void registerProcess(Process p, Runnable cleanup) {
        ACTIVE_DOWNLOAD_PROCESSES.add(p);
        if (cleanup != null) {
            ACTIVE_DOWNLOAD_CLEANUPS.put(p, cleanup);
        }
    }

    static void unregisterProcess(Process p) {
        ACTIVE_DOWNLOAD_PROCESSES.remove(p);
        ACTIVE_DOWNLOAD_CLEANUPS.remove(p);
    }

    // ==================== Subprocess execution ====================

    public static ProcessResult runYtdlpCommand(List<String> command, long timeout, TimeUnit unit, String threadName) throws Exception {
        ProcessBuilder pb = new ProcessBuilder(command);
        pb.redirectErrorStream(true);
        Process process = pb.start();
        ACTIVE_DOWNLOAD_PROCESSES.add(process);

        StringBuilder output = new StringBuilder();
        Thread readerThread = new Thread(() -> {
            try (BufferedReader reader = new BufferedReader(new InputStreamReader(process.getInputStream(), StandardCharsets.UTF_8))) {
                String line;
                while ((line = reader.readLine()) != null) {
                    output.append(line).append('\n');
                }
            } catch (Exception ignored) {
            }
        }, threadName);
        readerThread.setDaemon(true);
        readerThread.start();

        boolean finished;
        try {
            finished = process.waitFor(timeout, unit);
        } finally {
            ACTIVE_DOWNLOAD_PROCESSES.remove(process);
        }

        if (!finished) {
            process.destroyForcibly();
            try {
                process.waitFor(3, TimeUnit.SECONDS);
            } catch (Exception ignored) {
            }
        }

        try {
            readerThread.join(1500L);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }

        return new ProcessResult(finished ? process.exitValue() : -1, !finished, output.toString());
    }

    // ==================== Platform detection ====================

    private static Os detectOs() {
        String name = System.getProperty("os.name", "").toLowerCase(Locale.ROOT);
        if (name.contains("win")) return Os.WINDOWS;
        if (name.contains("mac") || name.contains("darwin")) return Os.MACOS;
        if (name.contains("nix") || name.contains("nux") || name.contains("aix")) return Os.LINUX;
        return Os.OTHER;
    }

    private static Arch detectArch() {
        String arch = System.getProperty("os.arch", "").toLowerCase(Locale.ROOT);
        if (arch.contains("aarch64") || arch.contains("arm64")) return Arch.ARM64;
        if (arch.contains("amd64") || arch.contains("x86_64") || arch.contains("x64")) return Arch.X64;
        return Arch.OTHER;
    }

    public static String ytdlpBinaryName() {
        return HOST_OS == Os.WINDOWS ? "yt-dlp.exe" : "yt-dlp";
    }

    public static String ffmpegBinaryName() {
        return HOST_OS == Os.WINDOWS ? "ffmpeg.exe" : "ffmpeg";
    }

    private static String ytdlpDownloadUrl() {
        String base = "https://github.com/yt-dlp/yt-dlp/releases/latest/download/";
        return switch (HOST_OS) {
            case WINDOWS -> base + "yt-dlp.exe";
            case LINUX -> base + (HOST_ARCH == Arch.ARM64 ? "yt-dlp_linux_aarch64" : "yt-dlp_linux");
            case MACOS -> base + "yt-dlp_macos";
            case OTHER -> null;
        };
    }

    /**
     * BtbN ships builds for Windows and Linux (x64 + arm64) only - there is
     * no macOS build in that project at all, so the old osx64 URL returned
     * HTTP 404 on every Mac and users were forced to install ffmpeg by hand.
     * For macOS we use Martin Riedl's static builds, which cover both
     * Apple Silicon (arm64) and Intel (amd64) as single-binary zips.
     */
    private static String ffmpegDownloadUrl() {
        String base = "https://github.com/BtbN/FFmpeg-Builds/releases/download/latest/ffmpeg-master-latest-";
        return switch (HOST_OS) {
            case WINDOWS -> base + "win64-gpl.zip";
            case LINUX -> base + (HOST_ARCH == Arch.ARM64 ? "linuxarm64-gpl.tar.xz" : "linux64-gpl.tar.xz");
            case MACOS -> "https://ffmpeg.martin-riedl.de/redirect/latest/macos/"
                + (HOST_ARCH == Arch.ARM64 ? "arm64" : "amd64") + "/release/ffmpeg.zip";
            case OTHER -> null;
        };
    }

    // ==================== Tool availability ====================

    public static boolean isYtdlpAvailable() {
        if (ytdlpChecked) return ytdlpAvailable;

        Path ytdlp = getYtdlpPath();
        ytdlpAvailable = Files.isRegularFile(ytdlp) && Files.isExecutable(ytdlp);
        ytdlpChecked = true;
        return ytdlpAvailable;
    }

    public static boolean isDownloading() {
        return ytdlpDownloading;
    }

    public static int getDownloadProgress() {
        return ytdlpDownloadProgress;
    }

    public static void downloadYtdlpAsync() {
        if (ytdlpDownloading || ytdlpAvailable) return;

        Thread t = new Thread(YtdlpToolManager::ensureYtdlpAvailable, "Collins-YtdlpDownload");
        t.setDaemon(true);
        t.start();
    }

    /** Downloads ffmpeg in the background if not already present. Safe to call multiple times. */
    public static void downloadFfmpegAsync() {
        if (ffmpegAvailable) return;

        Thread t = new Thread(YtdlpToolManager::ensureFfmpegAvailable, "Collins-FfmpegDownload");
        t.setDaemon(true);
        t.start();
    }

    public static boolean ensureYtdlpAvailable() {
        if (ytdlpAvailable) return true;

        synchronized (TOOL_LOCK) {
            Path ytdlp = getYtdlpPath();
            if (Files.isRegularFile(ytdlp)) {
                ytdlpAvailable = true;
                ytdlpChecked = true;
                return true;
            }

            dbg("ensureYtdlpAvailable: downloading yt-dlp...");
            ytdlpDownloading = true;
            ytdlpDownloadProgress = 0;

            try {
                String url = ytdlpDownloadUrl();
                if (url == null) {
                    dbg("ensureYtdlpAvailable: no yt-dlp build for " + HOST_OS + "/" + HOST_ARCH);
                    return false;
                }
                Files.createDirectories(getToolsDir());
                downloadFile(url, ytdlp, true);
                ytdlpAvailable = Files.isRegularFile(ytdlp);
                if (ytdlpAvailable) ensureExecutable(ytdlp);
                ytdlpChecked = true;
                return ytdlpAvailable;
            } catch (Exception e) {
                dbg("ensureYtdlpAvailable: download error " + e.getMessage());
                return false;
            } finally {
                ytdlpDownloading = false;
            }
        }
    }

    public static boolean tryRefreshYtdlpBinary() {
        long now = System.currentTimeMillis();
        if ((now - lastYtdlpRefreshAttemptMs) < YTDLP_REFRESH_COOLDOWN_MS) {
            return false;
        }

        synchronized (TOOL_LOCK) {
            now = System.currentTimeMillis();
            if ((now - lastYtdlpRefreshAttemptMs) < YTDLP_REFRESH_COOLDOWN_MS) {
                return false;
            }
            lastYtdlpRefreshAttemptMs = now;

            try {
                String url = ytdlpDownloadUrl();
                if (url == null) {
                    dbg("tryRefreshYtdlpBinary: no yt-dlp build for " + HOST_OS + "/" + HOST_ARCH);
                    return false;
                }
                dbg("tryRefreshYtdlpBinary: refreshing yt-dlp after resolution failure");
                Files.createDirectories(getToolsDir());
                downloadFile(url, getYtdlpPath(), false);
                Path bin = getYtdlpPath();
                ytdlpAvailable = Files.isRegularFile(bin);
                if (ytdlpAvailable) ensureExecutable(bin);
                ytdlpChecked = ytdlpAvailable;
                dbg("tryRefreshYtdlpBinary: refreshed=" + ytdlpAvailable);
                return ytdlpAvailable;
            } catch (Exception e) {
                dbg("tryRefreshYtdlpBinary: refresh failed " + e.getMessage());
                return false;
            }
        }
    }

    public static boolean ensureFfmpegAvailable() {
        if (ffmpegChecked && ffmpegAvailable) return true;

        synchronized (TOOL_LOCK) {
            Path ffmpeg = getFfmpegPath();
            if (Files.isRegularFile(ffmpeg)) {
                ffmpegAvailable = true;
                ffmpegChecked = true;
                return true;
            }

            try {
                String url = ffmpegDownloadUrl();
                if (url == null) {
                    dbg("ensureFfmpegAvailable: no ffmpeg build for " + HOST_OS + "/" + HOST_ARCH
                        + "; install ffmpeg manually and put it on PATH");
                    return false;
                }
                Files.createDirectories(getToolsDir());
                boolean isZip = url.endsWith(".zip");
                Path archiveTmp = getToolsDir().resolve(isZip ? "ffmpeg.zip.tmp" : "ffmpeg.tar.xz.tmp");
                downloadFile(url, archiveTmp, false);

                ffmpegAvailable = isZip
                    ? extractFfmpegFromZip(archiveTmp, ffmpeg)
                    : extractFfmpegFromTarXz(archiveTmp, ffmpeg);

                Files.deleteIfExists(archiveTmp);
                if (ffmpegAvailable) ensureExecutable(ffmpeg);
                ffmpegChecked = true;
                return ffmpegAvailable;
            } catch (Exception e) {
                dbg("ensureFfmpegAvailable: error " + e.getMessage());
                return false;
            }
        }
    }

    // ==================== File download ====================

    private static boolean downloadFile(String urlStr, Path target, boolean trackProgress) throws Exception {
        Path tmp = target.resolveSibling(target.getFileName() + ".tmp");
        Files.deleteIfExists(tmp);

        URL url = new URL(urlStr);
        HttpURLConnection conn = (HttpURLConnection) url.openConnection();
        conn.setInstanceFollowRedirects(true);
        conn.setConnectTimeout(30_000);
        conn.setReadTimeout(300_000);
        conn.setRequestProperty("User-Agent", "Mozilla/5.0 Collins-Fabric");

        int code = conn.getResponseCode();
        if (code != 200) {
            conn.disconnect();
            return false;
        }

        long contentLength = conn.getContentLengthLong();
        try (InputStream in = conn.getInputStream(); var out = Files.newOutputStream(tmp)) {
            byte[] buf = new byte[64 * 1024];
            long written = 0;
            int r;
            while ((r = in.read(buf)) >= 0) {
                out.write(buf, 0, r);
                written += r;
                if (trackProgress && contentLength > 0) {
                    ytdlpDownloadProgress = (int) (written * 100 / contentLength);
                }
            }
        }
        conn.disconnect();
        Files.move(tmp, target, StandardCopyOption.REPLACE_EXISTING);
        return true;
    }

    // ==================== Binary path resolution ====================

    public static Path getYtdlpPath() {
        String name = ytdlpBinaryName();
        try {
            return getToolsDir().resolve(name);
        } catch (Exception e) {
            return Path.of("collins-tools", name);
        }
    }

    public static Path getFfmpegPath() {
        String name = ffmpegBinaryName();
        try {
            return getToolsDir().resolve(name);
        } catch (Exception e) {
            return Path.of("collins-tools", name);
        }
    }

    public static Path getToolsDir() {
        try {
            return FabricLoader.getInstance().getGameDir().resolve("collins-tools");
        } catch (Exception e) {
            return Path.of("collins-tools");
        }
    }

    // ==================== Executable permissions ====================

    /**
     * Mark {@code path} as executable on POSIX systems. Without this the
     * downloaded yt-dlp / ffmpeg binary is created with the JVM's default
     * 644 permissions and {@link ProcessBuilder#start()} fails with
     * {@code IOException: Cannot run program ...: error=13, Permission
     * denied}.
     */
    private static void ensureExecutable(Path path) {
        if (!POSIX || path == null) return;
        try {
            java.util.Set<java.nio.file.attribute.PosixFilePermission> perms = java.util.EnumSet.of(
                java.nio.file.attribute.PosixFilePermission.OWNER_READ,
                java.nio.file.attribute.PosixFilePermission.OWNER_WRITE,
                java.nio.file.attribute.PosixFilePermission.OWNER_EXECUTE,
                java.nio.file.attribute.PosixFilePermission.GROUP_READ,
                java.nio.file.attribute.PosixFilePermission.GROUP_EXECUTE,
                java.nio.file.attribute.PosixFilePermission.OTHERS_READ,
                java.nio.file.attribute.PosixFilePermission.OTHERS_EXECUTE);
            Files.setPosixFilePermissions(path, perms);
        } catch (Exception e) {
            try { path.toFile().setExecutable(true, false); } catch (Exception ignored) {}
        }
    }

    // ==================== Archive extraction ====================

    private static boolean extractFfmpegFromZip(Path zipFile, Path ffmpegTarget) throws Exception {
        String wanted = ffmpegBinaryName();
        try (ZipInputStream zis = new ZipInputStream(Files.newInputStream(zipFile))) {
            ZipEntry entry;
            while ((entry = zis.getNextEntry()) != null) {
                String name = entry.getName();
                if (entry.isDirectory()) { zis.closeEntry(); continue; }
                if (name.endsWith("/" + wanted) || name.endsWith("\\" + wanted) || name.equals(wanted)) {
                    Files.copy(zis, ffmpegTarget, StandardCopyOption.REPLACE_EXISTING);
                    return true;
                }
                zis.closeEntry();
            }
        }
        return false;
    }

    /**
     * Extract {@code ffmpeg} from a {@code .tar.xz} archive by shelling
     * out to the system {@code tar}. Every Linux / macOS host has a
     * {@code tar} that understands {@code -J} (xz), so this avoids
     * pulling in Apache Commons Compress just for the bootstrap path.
     */
    private static boolean extractFfmpegFromTarXz(Path archive, Path ffmpegTarget) {
        Path stage = null;
        try {
            stage = Files.createTempDirectory(getToolsDir(), "ffmpeg-stage-");
            ProcessBuilder pb = new ProcessBuilder("tar", "-xJf", archive.toAbsolutePath().toString(),
                "-C", stage.toAbsolutePath().toString());
            pb.redirectErrorStream(true);
            Process p = pb.start();
            try (var in = p.getInputStream()) {
                byte[] buf = new byte[8 * 1024];
                while (in.read(buf) >= 0) { /* drain */ }
            }
            int rc = p.waitFor();
            if (rc != 0) {
                dbg("tar exited with code " + rc);
                return false;
            }
            String wanted = ffmpegBinaryName();
            Path[] found = new Path[] { null };
            try (var stream = Files.walk(stage)) {
                stream.filter(Files::isRegularFile).forEach(path -> {
                    if (found[0] == null && path.getFileName().toString().equals(wanted)) {
                        found[0] = path;
                    }
                });
            }
            if (found[0] == null) return false;
            Files.copy(found[0], ffmpegTarget, StandardCopyOption.REPLACE_EXISTING);
            return true;
        } catch (Exception e) {
            dbg("tar extract error: " + e.getMessage());
            return false;
        } finally {
            if (stage != null) {
                try (var stream = Files.walk(stage)) {
                    stream.sorted((a, b) -> b.getNameCount() - a.getNameCount())
                        .forEach(p -> { try { Files.deleteIfExists(p); } catch (Exception ignored) {} });
                } catch (Exception ignored) {}
            }
        }
    }

    // ==================== Version / update ====================

    public static String getYtdlpVersion() {
        if (!ytdlpAvailable) return "not installed";

        try {
            Path ytdlp = getYtdlpPath();
            ProcessResult result = runYtdlpCommand(List.of(ytdlp.toString(), "--version"), 5, TimeUnit.SECONDS, "Collins-YTDLP-Version");
            if (result.timedOut()) return "timeout";
            String version = result.output().lines().findFirst().orElse(null);
            return version != null ? version.trim() : "unknown";
        } catch (Exception e) {
            return "error: " + e.getMessage();
        }
    }

    public static boolean updateYtdlp() {
        if (!ytdlpAvailable) return false;

        try {
            Path ytdlp = getYtdlpPath();
            ProcessResult result = runYtdlpCommand(List.of(ytdlp.toString(), "-U"), 120, TimeUnit.SECONDS, "Collins-YTDLP-Update");
            return !result.timedOut() && result.exitCode() == 0;
        } catch (Exception e) {
            dbg("updateYtdlp: error " + e.getMessage());
            return false;
        }
    }

    static void dbg(String msg) {
        if (!DEBUG) return;
        try {
            System.out.println("[CollinsYT] " + msg);
        } catch (Exception ignored) {
        }
    }
}
