package org.sawiq.collins.fabric.client.video.source;

import org.sawiq.collins.fabric.client.video.screen.VideoPlayer;

import net.fabricmc.loader.api.FabricLoader;

import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Disk cache management for downloaded video files.
 * Extracted from {@link VideoPlayer} to separate cache lifecycle from
 * the playback pipeline.
 */
public final class VideoCache {

    private VideoCache() {
    }

    private static final boolean DEBUG = VideoPlayer.DEBUG;

    public static void dbg(String msg) {
        if (!DEBUG) return;
        try {
            System.out.println("[CollinsVideo] " + msg);
        } catch (Exception ignored) {
        }
    }

    // ==================== Cache fields ====================

    static final long DISK_CACHE_MAX_BYTES = 16L * 1024L * 1024L * 1024L;
    private static final long DISK_CACHE_FAIL_COOLDOWN_MS = 10_000L;

    static final ConcurrentHashMap<String, Object> DISK_CACHE_LOCKS = new ConcurrentHashMap<>();

    /**
     * Cooldown timestamps for disk-cache fallback failures. Bounded LRU so
     * a stream of consistently-failing URLs (e.g. a malformed playlist
     * polled in a tight loop) cannot accumulate entries forever.
     */
    private static final int DISK_CACHE_LAST_FAIL_MAX = 64;
    @SuppressWarnings("serial")
    public static final java.util.Map<String, Long> DISK_CACHE_LAST_FAIL_MS =
        java.util.Collections.synchronizedMap(
            new java.util.LinkedHashMap<String, Long>(16, 0.75f, true) {
                @Override
                protected boolean removeEldestEntry(java.util.Map.Entry<String, Long> eldest) {
                    return size() > DISK_CACHE_LAST_FAIL_MAX;
                }
            });

    // ==================== Records ====================

    public record CacheResult(Path path, String contentType) {
    }

    /** Information about the disk cache. */
    public record CacheInfo(Path cacheDir, long cacheSizeBytes, int fileCount, long freeSpaceBytes) {
        public long cacheSizeMb() { return cacheSizeBytes / (1024L * 1024L); }
        public long freeSpaceMb() { return freeSpaceBytes / (1024L * 1024L); }
        public long freeSpaceGb() { return freeSpaceBytes / (1024L * 1024L * 1024L); }
    }

    // ==================== Hashing ====================

    public static String sha256Hex(String s) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] dig = md.digest(s.getBytes(StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder(dig.length * 2);
            for (byte b : dig) {
                sb.append(Character.forDigit((b >>> 4) & 0xF, 16));
                sb.append(Character.forDigit(b & 0xF, 16));
            }
            return sb.toString();
        } catch (Exception e) {
            return Integer.toHexString(s.hashCode());
        }
    }

    // ==================== Cache directory ====================

    public static Path getCacheDir() {
        try {
            Path gameDir = FabricLoader.getInstance().getGameDir();
            String gameDirStr = gameDir.toString();

            boolean hasNonAscii = false;
            for (int i = 0; i < gameDirStr.length(); i++) {
                if (gameDirStr.charAt(i) > 127) {
                    hasNonAscii = true;
                    break;
                }
            }

            if (hasNonAscii) {
                String os = System.getProperty("os.name", "").toLowerCase(Locale.ROOT);
                if (os.contains("win")) {
                    try {
                        Path cacheDir = gameDir.resolve("collins-cache");
                        Files.createDirectories(cacheDir);

                        ProcessBuilder pb = new ProcessBuilder("cmd", "/c", "for", "%I", "in",
                            "(\"" + cacheDir.toString() + "\")", "do", "@echo", "%~sI");
                        pb.redirectErrorStream(true);
                        Process p = pb.start();
                        String shortPath = new String(p.getInputStream().readAllBytes(), java.nio.charset.StandardCharsets.UTF_8).trim();
                        p.waitFor(5, java.util.concurrent.TimeUnit.SECONDS);

                        if (shortPath != null && !shortPath.isBlank() && !shortPath.contains(" ") && Files.isDirectory(Path.of(shortPath))) {
                            boolean shortHasNonAscii = false;
                            for (int i = 0; i < shortPath.length(); i++) {
                                if (shortPath.charAt(i) > 127) {
                                    shortHasNonAscii = true;
                                    break;
                                }
                            }
                            if (!shortHasNonAscii) {
                                dbg("getCacheDir: using short path: " + shortPath);
                                return Path.of(shortPath);
                            }
                        }
                    } catch (Exception e) {
                        dbg("getCacheDir: failed to get short path: " + e.getMessage());
                    }

                    Path fallbackDir = Path.of("C:\\collins-cache");
                    try {
                        Files.createDirectories(fallbackDir);
                        dbg("getCacheDir: using fallback dir (non-ASCII in game path): " + fallbackDir);
                        return fallbackDir;
                    } catch (Exception e) {
                        String temp = System.getenv("TEMP");
                        if (temp != null && !temp.isBlank()) {
                            Path tempDir = Path.of(temp, "collins-cache");
                            Files.createDirectories(tempDir);
                            dbg("getCacheDir: using TEMP dir: " + tempDir);
                            return tempDir;
                        }
                    }
                }
            }

            return gameDir.resolve("collins-cache");
        } catch (Exception e) {
            return Path.of("collins-cache");
        }
    }

    // ==================== Cache file helpers ====================

    static Path findExistingCacheFile(Path dir, String hash) {
        try {
            Path bin = dir.resolve(hash + ".bin");
            if (Files.isRegularFile(bin)) return bin;

            try (var s = Files.list(dir)) {
                return s.filter(p -> {
                            try {
                                if (!Files.isRegularFile(p)) return false;
                                String n = p.getFileName().toString();
                                if (!n.startsWith(hash + ".")) return false;
                                if (n.endsWith(".part")) return false;
                                return true;
                            } catch (Exception e) {
                                return false;
                            }
                        })
                        .findFirst()
                        .orElse(null);
            }
        } catch (Exception ignored) {
            return null;
        }
    }

    static String guessCacheExtension(String url, String contentType) {
        try {
            if (contentType != null) {
                String ct = contentType.toLowerCase(Locale.ROOT);
                if (ct.contains("video/mp4")) return ".mp4";
                if (ct.contains("video/webm")) return ".webm";
                if (ct.contains("matroska") || ct.contains("video/x-matroska")) return ".mkv";
                if (ct.contains("video/quicktime")) return ".mov";
            }

            URL u = new URL(url);
            String path = u.getPath();
            if (path == null) return ".dat";
            int dot = path.lastIndexOf('.');
            if (dot < 0) return ".dat";
            String ext = path.substring(dot);
            if (ext.length() < 2 || ext.length() > 6) return ".dat";
            for (int i = 1; i < ext.length(); i++) {
                char ch = ext.charAt(i);
                if (!(ch >= 'a' && ch <= 'z') && !(ch >= 'A' && ch <= 'Z') && !(ch >= '0' && ch <= '9')) {
                    return ".dat";
                }
            }
            return ext.toLowerCase(Locale.ROOT);
        } catch (Exception ignored) {
            return ".dat";
        }
    }

    /**
     * Validates that a file is a proper MP4 by checking for ftyp and moov atoms.
     */
    static boolean isValidMediaFile(Path file) {
        if (file == null || !Files.isRegularFile(file)) return false;
        long fileSize;
        try {
            fileSize = Files.size(file);
            if (fileSize <= 0) return false;
            if (fileSize < 8 * 1024) {
                dbg("isValidMediaFile: file=" + file + " too small: " + fileSize + " bytes");
                return false;
            }
        } catch (Exception e) {
            return false;
        }

        try (var raf = new java.io.RandomAccessFile(file.toFile(), "r")) {
            byte[] header = new byte[8];
            raf.readFully(header);
            boolean hasFtyp = header[4] == 'f' && header[5] == 't' && header[6] == 'y' && header[7] == 'p';
            if (!hasFtyp) {
                dbg("isValidMediaFile: file=" + file + " no ftyp magic");
                return false;
            }

            raf.seek(0);
            boolean hasMoov = false;
            long pos = 0;
            byte[] atomHeader = new byte[8];

            for (int i = 0; i < 100 && pos < fileSize - 8; i++) {
                raf.seek(pos);
                int bytesRead = raf.read(atomHeader);
                if (bytesRead < 8) break;

                long atomSize = ((atomHeader[0] & 0xFFL) << 24) |
                               ((atomHeader[1] & 0xFFL) << 16) |
                               ((atomHeader[2] & 0xFFL) << 8) |
                               (atomHeader[3] & 0xFFL);

                String atomType = new String(atomHeader, 4, 4, StandardCharsets.US_ASCII);

                if ("moov".equals(atomType)) {
                    hasMoov = true;
                    dbg("isValidMediaFile: file=" + file + " found moov at pos=" + pos + " size=" + atomSize);
                    break;
                }

                if (atomSize == 0) {
                    break;
                } else if (atomSize == 1) {
                    byte[] extSize = new byte[8];
                    raf.read(extSize);
                    atomSize = ((extSize[0] & 0xFFL) << 56) |
                               ((extSize[1] & 0xFFL) << 48) |
                               ((extSize[2] & 0xFFL) << 40) |
                               ((extSize[3] & 0xFFL) << 32) |
                               ((extSize[4] & 0xFFL) << 24) |
                               ((extSize[5] & 0xFFL) << 16) |
                               ((extSize[6] & 0xFFL) << 8) |
                               (extSize[7] & 0xFFL);
                }

                if (atomSize < 8) {
                    dbg("isValidMediaFile: file=" + file + " invalid atom size=" + atomSize + " at pos=" + pos);
                    break;
                }

                pos += atomSize;
            }

            if (!hasMoov) {
                dbg("isValidMediaFile: file=" + file + " no moov atom found (file may be incomplete)");
                return false;
            }

            dbg("isValidMediaFile: file=" + file + " valid MP4 with moov atom");
            return true;

        } catch (Exception e) {
            dbg("isValidMediaFile: file=" + file + " error: " + e.getMessage());
            return false;
        }
    }

    static void enforceDiskCacheLimit(Path dir, long maxBytes) {
        try {
            if (!Files.isDirectory(dir)) return;

            List<Path> files = new ArrayList<>();
            long total = 0L;
            try (var s = Files.list(dir)) {
                s.forEach(p -> {
                    try {
                        if (Files.isRegularFile(p) && !p.getFileName().toString().endsWith(".part")) {
                            files.add(p);
                        }
                    } catch (Exception ignored) {
                    }
                });
            }

            for (Path p : files) {
                try {
                    total += Files.size(p);
                } catch (Exception ignored) {
                }
            }

            if (total <= maxBytes) return;

            files.sort(Comparator.comparingLong(p -> {
                try {
                    return Files.getLastModifiedTime(p).toMillis();
                } catch (Exception e) {
                    return 0L;
                }
            }));

            for (Path p : files) {
                if (total <= maxBytes) break;
                long sz = 0L;
                try {
                    sz = Files.size(p);
                } catch (Exception ignored) {
                }
                try {
                    Files.deleteIfExists(p);
                } catch (Exception ignored) {
                }
                total -= sz;
            }
        } catch (Exception ignored) {
        }
    }

    // ==================== Disk caching (with ProbeResult) ====================

    public static Path ensureCachedToDisk(String cacheKeyUrl, String downloadUrl, UrlResolver.ProbeResult pr,
                                   VideoPlayer.FrameSink sink, long sessionId, VideoPlayer player) {
        if (cacheKeyUrl == null || cacheKeyUrl.isBlank()) return null;
        if (downloadUrl == null || downloadUrl.isBlank()) return null;
        if (pr == null) return null;

        String key = cacheKeyUrl.trim();
        String u = UrlResolver.stripFragment(downloadUrl.trim());
        if (!(u.startsWith("http://") || u.startsWith("https://"))) return null;

        String hash = sha256Hex(key);
        Object lock = DISK_CACHE_LOCKS.computeIfAbsent(hash, k -> new Object());

        synchronized (lock) {
            try {
                dbg("cache: start keyHash=" + hash + " url=" + u);
                Path dir = getCacheDir();
                Files.createDirectories(dir);

                Path partFile = dir.resolve(hash + ".part");
                int waitAttempts = 0;
                while (Files.exists(partFile) && waitAttempts < 300) {
                    if (player != null && player.sessionId != sessionId) {
                        dbg("cache: session changed while waiting, aborting");
                        return null;
                    }
                    dbg("cache: waiting for download in progress keyHash=" + hash);
                    try {
                        Thread.sleep(1000);
                    } catch (InterruptedException ie) {
                        Thread.currentThread().interrupt();
                        return null;
                    }
                    waitAttempts++;
                }

                Path existing = findExistingCacheFile(dir, hash);
                if (existing != null && Files.isRegularFile(existing)) {
                    try {
                        long sz = Files.size(existing);
                        if (sz > 0 && sz <= DISK_CACHE_MAX_BYTES) {
                            if (isValidMediaFile(existing)) {
                                try {
                                    Files.setLastModifiedTime(existing, java.nio.file.attribute.FileTime.fromMillis(System.currentTimeMillis()));
                                } catch (Exception ignored) {
                                }
                                enforceDiskCacheLimit(dir, DISK_CACHE_MAX_BYTES);
                                DISK_CACHE_LAST_FAIL_MS.remove(hash);
                                dbg("cache: using valid existing file keyHash=" + hash);
                                if (sink != null) {
                                    try {
                                        sink.onCachedFileUsed(existing.toString(), sz);
                                    } catch (Exception ignored) {}
                                }
                                return existing;
                            } else {
                                dbg("cache: existing file invalid, re-downloading keyHash=" + hash);
                            }
                        }
                    } catch (Exception ignored) {
                    }
                    try {
                        Files.deleteIfExists(existing);
                    } catch (Exception ignored) {
                    }
                }

                Long lastFail = DISK_CACHE_LAST_FAIL_MS.get(hash);
                if (lastFail != null && (System.currentTimeMillis() - lastFail) < DISK_CACHE_FAIL_COOLDOWN_MS) {
                    dbg("cache: cooldown active keyHash=" + hash);
                    return null;
                }

                enforceDiskCacheLimit(dir, DISK_CACHE_MAX_BYTES);

                Path tmp = dir.resolve(hash + ".part");
                try {
                    Files.deleteIfExists(tmp);
                } catch (Exception ignored) {
                }

                HttpURLConnection c = (HttpURLConnection) new URL(u).openConnection();
                c.setInstanceFollowRedirects(true);
                c.setRequestMethod("GET");
                c.setConnectTimeout(15_000);
                c.setReadTimeout(60_000);
                c.setRequestProperty("User-Agent", "Mozilla/5.0 (Windows NT 10.0; Win64; x64)");
                c.setRequestProperty("Accept", "*/*");
                c.setRequestProperty("Accept-Encoding", "identity");

                int code = c.getResponseCode();
                if (code < 200 || code >= 400) {
                    dbg("cache: non-2xx code=" + code + " url=" + u);
                    c.disconnect();
                    DISK_CACHE_LAST_FAIL_MS.put(hash, System.currentTimeMillis());
                    return null;
                }

                long declaredLen = -1L;
                try {
                    declaredLen = c.getContentLengthLong();
                } catch (Exception ignored) {
                }
                dbg("cache: contentLength=" + declaredLen);
                if (declaredLen > DISK_CACHE_MAX_BYTES) {
                    c.disconnect();
                    DISK_CACHE_LAST_FAIL_MS.put(hash, System.currentTimeMillis());
                    return null;
                }

                String actualCt = null;
                try {
                    actualCt = c.getHeaderField("Content-Type");
                } catch (Exception ignored) {
                }
                dbg("cache: contentType=" + actualCt + " url=" + u);
                String ext = guessCacheExtension(u, actualCt != null ? actualCt : pr.contentType);
                Path dst = dir.resolve(hash + ext);

                long written = 0L;
                long lastProgressNs = 0L;
                long lastProgressBytes = 0L;
                try (InputStream in = c.getInputStream(); OutputStream out = Files.newOutputStream(tmp)) {
                    boolean ctHtml = false;
                    try {
                        String baseCt = (actualCt != null) ? actualCt : pr.contentType;
                        if (baseCt != null) {
                            String ct = baseCt.toLowerCase(Locale.ROOT);
                            ctHtml = ct.startsWith("text/html");
                        }
                    } catch (Exception ignored) {
                    }

                    byte[] buf = new byte[64 * 1024];
                    int r;
                    while ((r = in.read(buf)) >= 0) {
                        if (written == 0L && ctHtml) {
                            int n = Math.min(r, 512);
                            String head;
                            try {
                                head = new String(buf, 0, n, StandardCharsets.UTF_8).toLowerCase(Locale.ROOT);
                            } catch (Exception e) {
                                head = "";
                            }
                            if (head.contains("<html") || head.contains("<!doctype") || head.contains("<head") || head.contains("<body")) {
                                try {
                                    Files.deleteIfExists(tmp);
                                } catch (Exception ignored) {
                                }
                                DISK_CACHE_LAST_FAIL_MS.put(hash, System.currentTimeMillis());
                                return null;
                            }
                        }

                        out.write(buf, 0, r);
                        written += r;

                        // Push a progress update at least once per
                        // second OR once per 16 MB written, whichever
                        // comes first. The previous "every 10 MB" gate
                        // left the HUD stuck on "Preparing..." for
                        // tens of seconds at a time when downloading a
                        // multi-gigabyte movie over a slow link, which
                        // looked like a hard freeze to users.
                        long nowProgressNs = System.nanoTime();
                        boolean dueByTime = (nowProgressNs - lastProgressNs) >= 1_000_000_000L;
                        boolean dueByBytes = (written - lastProgressBytes) >= (16L * 1024L * 1024L);
                        if (lastProgressNs == 0L || dueByTime || dueByBytes) {
                            lastProgressNs = nowProgressNs;
                            lastProgressBytes = written;
                            long writtenMb = written / (1024L * 1024L);
                            long totalMb = declaredLen > 0 ? declaredLen / (1024L * 1024L) : -1;
                            int pct = declaredLen > 0 ? (int) (written * 100L / declaredLen) : -1;

                            if (declaredLen > 0) {
                                dbg("cache: downloading... " + writtenMb + " MB / " + totalMb + " MB (" + pct + "%)");
                            } else {
                                dbg("cache: downloading... " + writtenMb + " MB");
                            }

                            if (sink != null) {
                                sink.onDownloadProgress(Math.max(0, pct), writtenMb, Math.max(0, totalMb));
                            }

                            if (player != null && player.sessionId != sessionId) {
                                dbg("cache: session changed during download, aborting");
                                try {
                                    Files.deleteIfExists(tmp);
                                } catch (Exception ignored) {
                                }
                                return null;
                            }
                        }

                        if (written > DISK_CACHE_MAX_BYTES) {
                            try {
                                Files.deleteIfExists(tmp);
                            } catch (Exception ignored) {
                            }
                            DISK_CACHE_LAST_FAIL_MS.put(hash, System.currentTimeMillis());
                            return null;
                        }
                    }
                } finally {
                    c.disconnect();
                }

                dbg("cache: downloaded bytes=" + written + " -> " + dst);

                try {
                    Files.move(tmp, dst, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
                    dbg("cache: atomic move succeeded");
                } catch (Exception e) {
                    dbg("cache: atomic move failed, trying regular move: " + e.getMessage());
                    try {
                        Files.move(tmp, dst, StandardCopyOption.REPLACE_EXISTING);
                        dbg("cache: regular move succeeded");
                    } catch (Exception moveErr) {
                        dbg("cache: regular move also failed: " + moveErr.getMessage());
                        try {
                            Files.deleteIfExists(tmp);
                        } catch (Exception ignored2) {
                        }
                        DISK_CACHE_LAST_FAIL_MS.put(hash, System.currentTimeMillis());
                        return null;
                    }
                }

                try {
                    long sz = Files.size(dst);
                    dbg("cache: final file size=" + sz);
                    if (sz <= 0 || sz > DISK_CACHE_MAX_BYTES) {
                        dbg("cache: invalid file size, deleting");
                        try {
                            Files.deleteIfExists(dst);
                        } catch (Exception ignored) {
                        }
                        DISK_CACHE_LAST_FAIL_MS.put(hash, System.currentTimeMillis());
                        return null;
                    }
                } catch (Exception e) {
                    dbg("cache: failed to check file size: " + e.getMessage());
                }

                enforceDiskCacheLimit(dir, DISK_CACHE_MAX_BYTES);
                DISK_CACHE_LAST_FAIL_MS.remove(hash);
                dbg("cache: success, returning " + dst);
                return dst;
            } catch (Exception e) {
                dbg("cache: exception " + e);
                DISK_CACHE_LAST_FAIL_MS.put(hash, System.currentTimeMillis());
                return null;
            } finally {
                DISK_CACHE_LOCKS.remove(hash, lock);
            }
        }
    }

    // ==================== Disk caching (fallback, no ProbeResult) ====================

    public static CacheResult ensureCachedToDiskFallback(String cacheKeyUrl, String downloadUrl,
                                                  VideoPlayer.FrameSink sink, long sessionId, VideoPlayer player) {
        if (cacheKeyUrl == null || cacheKeyUrl.isBlank()) return null;
        if (downloadUrl == null || downloadUrl.isBlank()) return null;

        String key = cacheKeyUrl.trim();
        String u0 = UrlResolver.stripFragment(downloadUrl.trim());
        if (!(u0.startsWith("http://") || u0.startsWith("https://"))) return null;

        String hash = sha256Hex(key);
        Object lock = DISK_CACHE_LOCKS.computeIfAbsent(hash, k -> new Object());

        synchronized (lock) {
            try {
                dbg("cacheFallback: start keyHash=" + hash + " url=" + u0);
                Path dir = getCacheDir();
                Files.createDirectories(dir);

                Path partFile = dir.resolve(hash + ".part");
                int waitAttempts = 0;
                while (Files.exists(partFile) && waitAttempts < 300) {
                    if (player != null && player.sessionId != sessionId) {
                        dbg("cacheFallback: session changed while waiting, aborting");
                        return null;
                    }
                    dbg("cacheFallback: waiting for download in progress keyHash=" + hash);
                    try {
                        Thread.sleep(1000);
                    } catch (InterruptedException ie) {
                        Thread.currentThread().interrupt();
                        return null;
                    }
                    waitAttempts++;
                }

                Path existing = findExistingCacheFile(dir, hash);
                if (existing != null && Files.isRegularFile(existing)) {
                    try {
                        long sz = Files.size(existing);
                        if (sz > 0 && sz <= DISK_CACHE_MAX_BYTES) {
                            if (isValidMediaFile(existing)) {
                                try {
                                    Files.setLastModifiedTime(existing, java.nio.file.attribute.FileTime.fromMillis(System.currentTimeMillis()));
                                } catch (Exception ignored) {
                                }
                                enforceDiskCacheLimit(dir, DISK_CACHE_MAX_BYTES);
                                DISK_CACHE_LAST_FAIL_MS.remove(hash);
                                dbg("cacheFallback: using valid existing file keyHash=" + hash);
                                if (sink != null) {
                                    try {
                                        sink.onCachedFileUsed(existing.toString(), sz);
                                    } catch (Exception ignored) {}
                                }
                                return new CacheResult(existing, null);
                            } else {
                                dbg("cacheFallback: existing file invalid, re-downloading keyHash=" + hash);
                            }
                        }
                    } catch (Exception ignored) {
                    }
                    try {
                        Files.deleteIfExists(existing);
                    } catch (Exception ignored) {
                    }
                }

                Long lastFail = DISK_CACHE_LAST_FAIL_MS.get(hash);
                if (lastFail != null && (System.currentTimeMillis() - lastFail) < DISK_CACHE_FAIL_COOLDOWN_MS) {
                    dbg("cacheFallback: cooldown active keyHash=" + hash);
                    return null;
                }

                enforceDiskCacheLimit(dir, DISK_CACHE_MAX_BYTES);

                Path tmp = dir.resolve(hash + ".part");
                try {
                    Files.deleteIfExists(tmp);
                } catch (Exception ignored) {
                }

                String cur = u0;
                String ref = null;
                HttpURLConnection c = null;
                String ct = null;

                for (int i = 0; i < 8; i++) {
                    URL base = new URL(cur);
                    c = (HttpURLConnection) base.openConnection();
                    c.setInstanceFollowRedirects(false);
                    c.setRequestMethod("GET");
                    c.setConnectTimeout(15_000);
                    c.setReadTimeout(60_000);
                    c.setRequestProperty("User-Agent", "Mozilla/5.0 (Windows NT 10.0; Win64; x64)");
                    c.setRequestProperty("Accept", "*/*");
                    c.setRequestProperty("Accept-Encoding", "identity");
                    c.setRequestProperty("Accept-Language", "en-US,en;q=0.9");
                    c.setRequestProperty("Connection", "keep-alive");
                    if (ref != null && !ref.isBlank()) {
                        c.setRequestProperty("Referer", ref);
                    }

                    int code = c.getResponseCode();
                    dbg("cacheFallback: GET " + cur + " -> " + code);
                    if (code >= 300 && code < 400) {
                        String loc = c.getHeaderField("Location");
                        c.disconnect();
                        if (loc == null || loc.isBlank()) {
                            dbg("cacheFallback: redirect without Location");
                            DISK_CACHE_LAST_FAIL_MS.put(hash, System.currentTimeMillis());
                            return null;
                        }
                        URL next = new URL(base, loc);
                        ref = cur;
                        cur = next.toString();
                        continue;
                    }

                    if (code < 200 || code >= 400) {
                        dbg("cacheFallback: non-2xx code=" + code + " url=" + cur);
                        c.disconnect();
                        DISK_CACHE_LAST_FAIL_MS.put(hash, System.currentTimeMillis());
                        return null;
                    }

                    try {
                        ct = c.getHeaderField("Content-Type");
                    } catch (Exception ignored) {
                        ct = null;
                    }

                    try {
                        String host = "";
                        try {
                            host = base.getHost();
                        } catch (Exception ignored) {
                        }
                        String hostLower = (host == null) ? "" : host.toLowerCase(Locale.ROOT);
                        boolean isSurl = hostLower.equals("surl.lu") || hostLower.endsWith(".surl.lu")
                                || hostLower.equals("surl.li") || hostLower.endsWith(".surl.li");
                        boolean ctHtml = (ct != null && ct.toLowerCase(Locale.ROOT).startsWith("text/html"));

                        if (isSurl || ctHtml) {
                            String html = null;
                            try (InputStream in = c.getInputStream()) {
                                html = UrlResolver.readLimitedUtf8(in, 256 * 1024);
                            } catch (Exception ignored) {
                            }
                            String extracted = UrlResolver.extractLikelyMediaUrl(html);
                            c.disconnect();
                            if (extracted != null && !extracted.isBlank() && !extracted.equalsIgnoreCase(cur)) {
                                dbg("cacheFallback: extracted media url=" + extracted);
                                ref = cur;
                                cur = extracted;
                                c = null;
                                ct = null;
                                continue;
                            }
                            dbg("cacheFallback: html page without media url");
                            DISK_CACHE_LAST_FAIL_MS.put(hash, System.currentTimeMillis());
                            return null;
                        }
                    } catch (Exception ignored) {
                    }
                    break;
                }

                if (c == null) {
                    dbg("cacheFallback: failed to open connection");
                    DISK_CACHE_LAST_FAIL_MS.put(hash, System.currentTimeMillis());
                    return null;
                }

                long declaredLen = -1L;
                try {
                    declaredLen = c.getContentLengthLong();
                } catch (Exception ignored) {
                }
                dbg("cacheFallback: contentType=" + ct + " contentLength=" + declaredLen + " finalUrl=" + cur);
                if (declaredLen > DISK_CACHE_MAX_BYTES) {
                    c.disconnect();
                    DISK_CACHE_LAST_FAIL_MS.put(hash, System.currentTimeMillis());
                    return null;
                }

                String ext = guessCacheExtension(cur, ct);
                Path dst = dir.resolve(hash + ext);

                long written = 0L;
                long lastProgressNs = 0L;
                long lastProgressBytes = 0L;
                try (InputStream in = c.getInputStream(); OutputStream out = Files.newOutputStream(tmp)) {
                    boolean ctHtml = false;
                    try {
                        if (ct != null) {
                            String ctl = ct.toLowerCase(Locale.ROOT);
                            ctHtml = ctl.startsWith("text/html");
                        }
                    } catch (Exception ignored) {
                    }

                    byte[] buf = new byte[64 * 1024];
                    int r;
                    while ((r = in.read(buf)) >= 0) {
                        if (written == 0L) {
                            int n = Math.min(r, 512);
                            String head;
                            try {
                                head = new String(buf, 0, n, StandardCharsets.UTF_8).toLowerCase(Locale.ROOT);
                            } catch (Exception e) {
                                head = "";
                            }
                            if (ctHtml || head.contains("<html") || head.contains("<!doctype") || head.contains("<head") || head.contains("<body")) {
                                if (head.contains("<html") || head.contains("<!doctype") || head.contains("<head") || head.contains("<body")) {
                                    try {
                                        Files.deleteIfExists(tmp);
                                    } catch (Exception ignored) {
                                    }
                                    DISK_CACHE_LAST_FAIL_MS.put(hash, System.currentTimeMillis());
                                    return null;
                                }
                            }
                        }

                        out.write(buf, 0, r);
                        written += r;

                        // Push a progress update at least once per
                        // second OR once per 16 MB written, whichever
                        // comes first. The previous "every 10 MB" gate
                        // left the HUD stuck on "Preparing..." for
                        // tens of seconds at a time when downloading a
                        // multi-gigabyte movie over a slow link, which
                        // looked like a hard freeze to users.
                        long nowProgressNs = System.nanoTime();
                        boolean dueByTime = (nowProgressNs - lastProgressNs) >= 1_000_000_000L;
                        boolean dueByBytes = (written - lastProgressBytes) >= (16L * 1024L * 1024L);
                        if (lastProgressNs == 0L || dueByTime || dueByBytes) {
                            lastProgressNs = nowProgressNs;
                            lastProgressBytes = written;
                            long writtenMb = written / (1024L * 1024L);
                            long totalMb = declaredLen > 0 ? declaredLen / (1024L * 1024L) : -1;
                            int pct = declaredLen > 0 ? (int) (written * 100L / declaredLen) : -1;

                            if (declaredLen > 0) {
                                dbg("cacheFallback: downloading... " + writtenMb + " MB / " + totalMb + " MB (" + pct + "%)");
                            } else {
                                dbg("cacheFallback: downloading... " + writtenMb + " MB");
                            }

                            if (sink != null) {
                                sink.onDownloadProgress(Math.max(0, pct), writtenMb, Math.max(0, totalMb));
                            }

                            if (player != null && player.sessionId != sessionId) {
                                dbg("cacheFallback: session changed during download, aborting");
                                try {
                                    Files.deleteIfExists(tmp);
                                } catch (Exception ignored) {
                                }
                                return null;
                            }
                        }

                        if (written > DISK_CACHE_MAX_BYTES) {
                            try {
                                Files.deleteIfExists(tmp);
                            } catch (Exception ignored) {
                            }
                            DISK_CACHE_LAST_FAIL_MS.put(hash, System.currentTimeMillis());
                            return null;
                        }
                    }
                } finally {
                    try {
                        c.disconnect();
                    } catch (Exception ignored) {
                    }
                }

                dbg("cacheFallback: downloaded bytes=" + written + " -> " + dst);

                try {
                    Files.move(tmp, dst, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
                } catch (Exception e) {
                    try {
                        Files.move(tmp, dst, StandardCopyOption.REPLACE_EXISTING);
                    } catch (Exception ignored) {
                        try {
                            Files.deleteIfExists(tmp);
                        } catch (Exception ignored2) {
                        }
                        DISK_CACHE_LAST_FAIL_MS.put(hash, System.currentTimeMillis());
                        return null;
                    }
                }

                try {
                    long sz = Files.size(dst);
                    if (sz <= 0 || sz > DISK_CACHE_MAX_BYTES) {
                        try {
                            Files.deleteIfExists(dst);
                        } catch (Exception ignored) {
                        }
                        DISK_CACHE_LAST_FAIL_MS.put(hash, System.currentTimeMillis());
                        return null;
                    }
                } catch (Exception ignored) {
                }

                enforceDiskCacheLimit(dir, DISK_CACHE_MAX_BYTES);
                DISK_CACHE_LAST_FAIL_MS.remove(hash);
                return new CacheResult(dst, ct);
            } catch (Exception e) {
                dbg("cacheFallback: exception " + e);
                DISK_CACHE_LAST_FAIL_MS.put(hash, System.currentTimeMillis());
                return null;
            } finally {
                DISK_CACHE_LOCKS.remove(hash, lock);
            }
        }
    }

    // ==================== Public cache management API ====================

    /** Returns information about the disk cache. */
    public static CacheInfo getCacheInfo() {
        try {
            Path dir = getCacheDir();
            if (!Files.isDirectory(dir)) {
                long freeSpace = dir.getRoot() != null ?
                    dir.getRoot().toFile().getFreeSpace() : 0L;
                return new CacheInfo(dir, 0L, 0, freeSpace);
            }

            long totalSize = 0L;
            int count = 0;
            try (var stream = Files.walk(dir)) {
                var files = stream.toList();
                for (Path p : files) {
                    if (Files.isRegularFile(p) && !p.getFileName().toString().endsWith(".part")) {
                        try {
                            totalSize += Files.size(p);
                            count++;
                        } catch (Exception ignored) {}
                    }
                }
            }

            long freeSpace = dir.toFile().getFreeSpace();
            return new CacheInfo(dir, totalSize, count, freeSpace);
        } catch (Exception e) {
            return new CacheInfo(Path.of("collins-cache"), 0L, 0, 0L);
        }
    }

    /** Clears the entire disk cache and YouTube resolver cache. Returns bytes deleted. */
    public static long clearCache() {
        try {
            Path dir = getCacheDir();
            YouTubeResolver.clearCache();
            if (!Files.isDirectory(dir)) return 0L;

            long deleted = 0L;
            try (var stream = Files.walk(dir)) {
                var files = stream
                    .filter(Files::isRegularFile)
                    .sorted((a, b) -> Integer.compare(b.getNameCount(), a.getNameCount()))
                    .toList();
                for (Path p : files) {
                    try {
                        long sz = Files.size(p);
                        Files.deleteIfExists(p);
                        deleted += sz;
                    } catch (Exception ignored) {}
                }
            }
            return deleted;
        } catch (Exception e) {
            return 0L;
        }
    }

    /** Deletes a single cached file by path. */
    public static boolean deleteCachedFile(String filePath) {
        try {
            Path p = Path.of(filePath);
            if (Files.exists(p)) {
                Files.deleteIfExists(p);
                tryDeleteYoutubeMetadata(p);
                return true;
            }
        } catch (Exception ignored) {}
        return false;
    }

    private static void tryDeleteYoutubeMetadata(Path videoFile) {
        try {
            Path parent = videoFile.getParent();
            if (parent == null || !"youtube".equalsIgnoreCase(parent.getFileName().toString())) return;

            String fileName = videoFile.getFileName().toString();
            int dot = fileName.lastIndexOf('.');
            String baseName = dot > 0 ? fileName.substring(0, dot) : fileName;
            Files.deleteIfExists(parent.resolve(baseName + ".duration.txt"));
        } catch (Exception ignored) {
        }
    }

    /** Opens the cache folder in the OS file explorer. */
    public static void openCacheFolder() {
        try {
            Path dir = getCacheDir();
            Files.createDirectories(dir);

            String os = System.getProperty("os.name", "").toLowerCase(Locale.ROOT);
            if (os.contains("win")) {
                Runtime.getRuntime().exec(new String[]{"explorer", dir.toString()});
            } else if (os.contains("mac")) {
                Runtime.getRuntime().exec(new String[]{"open", dir.toString()});
            } else {
                Runtime.getRuntime().exec(new String[]{"xdg-open", dir.toString()});
            }
        } catch (Exception e) {
            dbg("openCacheFolder: failed " + e.getMessage());
        }
    }
}
