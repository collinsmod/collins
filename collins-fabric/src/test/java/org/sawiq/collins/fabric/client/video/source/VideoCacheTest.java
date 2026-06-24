package org.sawiq.collins.fabric.client.video.source;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Unit tests for {@link VideoCache} — pure-logic and file-system methods
 * that do not require network access or a running Minecraft/Fabric instance.
 *
 * <p>Tested methods:
 * <ul>
 *   <li>{@code sha256Hex} — deterministic hashing</li>
 *   <li>{@code guessCacheExtension} — content-type / URL heuristic</li>
 *   <li>{@code findExistingCacheFile} — cache file lookup by hash</li>
 *   <li>{@code isValidMediaFile} — MP4 ftyp+moov validation</li>
 *   <li>{@code enforceDiskCacheLimit} — LRU eviction by last-modified</li>
 *   <li>{@code DISK_CACHE_LAST_FAIL_MS} — bounded LRU fail-cooldown map</li>
 *   <li>{@code CacheInfo} / {@code CacheResult} records</li>
 * </ul>
 */
@DisplayName("VideoCache")
class VideoCacheTest {

    // ─── sha256Hex ────────────────────────────────────────────────────

    @Nested
    @DisplayName("sha256Hex")
    class Sha256Hex {

        @Test
        @DisplayName("produces deterministic 64-char hex for known input")
        void deterministic() {
            String h1 = VideoCache.sha256Hex("https://example.com/video.mp4");
            String h2 = VideoCache.sha256Hex("https://example.com/video.mp4");
            assertNotNull(h1);
            assertEquals(64, h1.length());
            assertEquals(h1, h2);
        }

        @Test
        @DisplayName("produces different hashes for different inputs")
        void differentInputs() {
            String h1 = VideoCache.sha256Hex("https://example.com/video.mp4");
            String h2 = VideoCache.sha256Hex("https://example.com/video.webm");
            assertNotEquals(h1, h2);
        }

        @Test
        @DisplayName("matches known SHA-256 of empty string")
        void emptyString() {
            // SHA-256("") = e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855
            assertEquals("e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855",
                    VideoCache.sha256Hex(""));
        }

        @Test
        @DisplayName("handles non-ASCII characters")
        void nonAscii() {
            String h = VideoCache.sha256Hex("https://пример.рф/видео.mp4");
            assertNotNull(h);
            assertEquals(64, h.length());
        }

        @Test
        @DisplayName("produces valid hex characters only")
        void validHex() {
            String h = VideoCache.sha256Hex("test-url-123");
            assertTrue(h.matches("[0-9a-f]{64}"));
        }
    }

    // ─── guessCacheExtension ──────────────────────────────────────────

    @Nested
    @DisplayName("guessCacheExtension")
    class GuessCacheExtension {

        @ParameterizedTest
        @CsvSource({
                "https://example.com/v.mp4, video/mp4, .mp4",
                "https://example.com/v.webm, video/webm, .webm",
                "https://example.com/v.mkv, video/x-matroska, .mkv",
                "https://example.com/v.mkv, matroska, .mkv",
                "https://example.com/v.mov, video/quicktime, .mov",
        })
        @DisplayName("uses content-type when available")
        void contentTypeBased(String url, String ct, String expected) {
            assertEquals(expected, VideoCache.guessCacheExtension(url, ct));
        }

        @Test
        @DisplayName("falls back to URL extension when content-type is null")
        void urlFallback() {
            assertEquals(".mp4",
                    VideoCache.guessCacheExtension("https://example.com/video.mp4", null));
        }

        @Test
        @DisplayName("falls back to URL extension when content-type is unknown")
        void unknownContentType() {
            assertEquals(".webm",
                    VideoCache.guessCacheExtension("https://example.com/clip.webm", "application/octet-stream"));
        }

        @Test
        @DisplayName("returns .dat for URL without extension")
        void noExtension() {
            assertEquals(".dat",
                    VideoCache.guessCacheExtension("https://example.com/noextension", null));
        }

        @Test
        @DisplayName("returns .dat for extension too long")
        void extensionTooLong() {
            assertEquals(".dat",
                    VideoCache.guessCacheExtension("https://example.com/file.verylong", null));
        }

        @Test
        @DisplayName("returns .dat for extension with special chars")
        void extensionWithSpecialChars() {
            assertEquals(".dat",
                    VideoCache.guessCacheExtension("https://example.com/file.m-p4", null));
        }

        @Test
        @DisplayName("lowercases the extension from URL")
        void lowercasesExtension() {
            assertEquals(".mp4",
                    VideoCache.guessCacheExtension("https://example.com/VIDEO.MP4", null));
        }

        @Test
        @DisplayName("returns .dat for malformed URL")
        void malformedUrl() {
            assertEquals(".dat",
                    VideoCache.guessCacheExtension("not-a-url", null));
        }

        @Test
        @DisplayName("handles URL with query string in extension fallback")
        void urlWithQuery() {
            // The URL parser extracts the path, which includes the extension
            assertEquals(".mp4",
                    VideoCache.guessCacheExtension("https://example.com/video.mp4?token=abc", null));
        }
    }

    // ─── findExistingCacheFile ────────────────────────────────────────

    @Nested
    @DisplayName("findExistingCacheFile")
    class FindExistingCacheFile {

        @Test
        @DisplayName("finds .bin file matching hash")
        void findsBinFile(@TempDir Path dir) throws Exception {
            String hash = "abc123";
            Path expected = dir.resolve(hash + ".bin");
            Files.write(expected, new byte[]{0, 1, 2});

            Path result = VideoCache.findExistingCacheFile(dir, hash);
            assertEquals(expected, result);
        }

        @Test
        @DisplayName("finds file with extension matching hash prefix")
        void findsExtensionFile(@TempDir Path dir) throws Exception {
            String hash = "abc123";
            Path expected = dir.resolve(hash + ".mp4");
            Files.write(expected, new byte[]{0, 1, 2});

            Path result = VideoCache.findExistingCacheFile(dir, hash);
            assertEquals(expected, result);
        }

        @Test
        @DisplayName("ignores .part files")
        void ignoresPartFiles(@TempDir Path dir) throws Exception {
            String hash = "abc123";
            Files.write(dir.resolve(hash + ".part"), new byte[]{0, 1, 2});

            Path result = VideoCache.findExistingCacheFile(dir, hash);
            assertNull(result);
        }

        @Test
        @DisplayName("returns null when no matching file exists")
        void noMatch(@TempDir Path dir) {
            Path result = VideoCache.findExistingCacheFile(dir, "nonexistent");
            assertNull(result);
        }

        @Test
        @DisplayName("returns null for non-existent directory")
        void nonExistentDir(@TempDir Path dir) {
            Path nonExistent = dir.resolve("no-such-dir");
            Path result = VideoCache.findExistingCacheFile(nonExistent, "anyhash");
            assertNull(result);
        }
    }

    // ─── isValidMediaFile ─────────────────────────────────────────────

    @Nested
    @DisplayName("isValidMediaFile")
    class IsValidMediaFile {

        @Test
        @DisplayName("returns false for null path")
        void nullPath() {
            assertFalse(VideoCache.isValidMediaFile(null));
        }

        @Test
        @DisplayName("returns false for non-existent file")
        void nonExistentFile(@TempDir Path dir) {
            assertFalse(VideoCache.isValidMediaFile(dir.resolve("no-such-file.mp4")));
        }

        @Test
        @DisplayName("returns false for file smaller than 8KB")
        void tooSmall(@TempDir Path dir) throws Exception {
            Path file = dir.resolve("small.mp4");
            Files.write(file, new byte[100]);
            assertFalse(VideoCache.isValidMediaFile(file));
        }

        @Test
        @DisplayName("returns false for file without ftyp magic")
        void noFtypMagic(@TempDir Path dir) throws Exception {
            Path file = dir.resolve("noftyp.mp4");
            byte[] data = new byte[8192];
            // Fill with non-ftyp data
            data[4] = 'x';
            data[5] = 'x';
            data[6] = 'x';
            data[7] = 'x';
            Files.write(file, data);
            assertFalse(VideoCache.isValidMediaFile(file));
        }

        @Test
        @DisplayName("returns true for valid MP4 with ftyp + moov")
        void validMp4(@TempDir Path dir) throws Exception {
            Path file = dir.resolve("valid.mp4");
            byte[] data = createMinimalMp4(8192);
            Files.write(file, data);
            assertTrue(VideoCache.isValidMediaFile(file));
        }

        @Test
        @DisplayName("returns false for ftyp but no moov within 100 atoms")
        void ftypNoMoov(@TempDir Path dir) throws Exception {
            Path file = dir.resolve("ftyp-only.mp4");
            byte[] data = new byte[8192];
            // ftyp atom: size=8, type=ftyp
            writeUInt32BE(data, 0, 8);
            data[4] = 'f'; data[5] = 't'; data[6] = 'y'; data[7] = 'p';
            // Next atom: size=8, type=free (not moov)
            writeUInt32BE(data, 8, 8);
            data[12] = 'f'; data[13] = 'r'; data[14] = 'e'; data[15] = 'e';
            Files.write(file, data);
            assertFalse(VideoCache.isValidMediaFile(file));
        }

        /** Creates a minimal MP4 with ftyp atom followed by moov atom. */
        private byte[] createMinimalMp4(int size) {
            byte[] data = new byte[size];
            // ftyp atom: size=8, type=ftyp
            writeUInt32BE(data, 0, 8);
            data[4] = 'f'; data[5] = 't'; data[6] = 'y'; data[7] = 'p';
            // moov atom: size=8, type=moov
            writeUInt32BE(data, 8, 8);
            data[12] = 'm'; data[13] = 'o'; data[14] = 'o'; data[15] = 'v';
            return data;
        }

        private void writeUInt32BE(byte[] data, int offset, long value) {
            data[offset]     = (byte) ((value >> 24) & 0xFF);
            data[offset + 1] = (byte) ((value >> 16) & 0xFF);
            data[offset + 2] = (byte) ((value >> 8) & 0xFF);
            data[offset + 3] = (byte) (value & 0xFF);
        }
    }

    // ─── enforceDiskCacheLimit ────────────────────────────────────────

    @Nested
    @DisplayName("enforceDiskCacheLimit")
    class EnforceDiskCacheLimit {

        @Test
        @DisplayName("does nothing when total under limit")
        void underLimit(@TempDir Path dir) throws Exception {
            Files.write(dir.resolve("a.bin"), new byte[1000]);
            Files.write(dir.resolve("b.bin"), new byte[2000]);

            VideoCache.enforceDiskCacheLimit(dir, 5000L);

            assertTrue(Files.exists(dir.resolve("a.bin")));
            assertTrue(Files.exists(dir.resolve("b.bin")));
        }

        @Test
        @DisplayName("evicts oldest files when over limit")
        void evictsOldest(@TempDir Path dir) throws Exception {
            Path oldFile = dir.resolve("old.bin");
            Path newFile = dir.resolve("new.bin");
            Files.write(oldFile, new byte[2000]);
            Files.write(newFile, new byte[2000]);

            // Make oldFile older
            Files.setLastModifiedTime(oldFile, FileTime.fromMillis(1000));
            Files.setLastModifiedTime(newFile, FileTime.fromMillis(2000));

            // Limit = 2500 bytes, total = 4000 → should evict oldFile
            VideoCache.enforceDiskCacheLimit(dir, 2500L);

            assertFalse(Files.exists(oldFile), "oldest file should be evicted");
            assertTrue(Files.exists(newFile), "newest file should survive");
        }

        @Test
        @DisplayName("ignores .part files in size calculation")
        void ignoresPartFiles(@TempDir Path dir) throws Exception {
            Files.write(dir.resolve("a.bin"), new byte[1000]);
            Files.write(dir.resolve("b.part"), new byte[10_000]);

            // Total real files = 1000, limit = 2000 → nothing should be deleted
            VideoCache.enforceDiskCacheLimit(dir, 2000L);

            assertTrue(Files.exists(dir.resolve("a.bin")));
            assertTrue(Files.exists(dir.resolve("b.part")));
        }

        @Test
        @DisplayName("does nothing for non-existent directory")
        void nonExistentDir(@TempDir Path dir) {
            // Should not throw
            VideoCache.enforceDiskCacheLimit(dir.resolve("no-such-dir"), 1000L);
        }

        @Test
        @DisplayName("evicts multiple files until under limit")
        void evictsMultiple(@TempDir Path dir) throws Exception {
            for (int i = 0; i < 5; i++) {
                Path f = dir.resolve("file" + i + ".bin");
                Files.write(f, new byte[1000]);
                Files.setLastModifiedTime(f, FileTime.fromMillis(1000L + i * 1000));
            }

            // Total = 5000, limit = 1500 → should evict 4 oldest, keep newest 1-2
            VideoCache.enforceDiskCacheLimit(dir, 1500L);

            int remaining = 0;
            for (int i = 0; i < 5; i++) {
                if (Files.exists(dir.resolve("file" + i + ".bin"))) remaining++;
            }
            assertTrue(remaining <= 2, "at most 2 files should remain (1000+500 bytes)");
        }
    }

    // ─── DISK_CACHE_LAST_FAIL_MS (bounded LRU) ────────────────────────

    @Nested
    @DisplayName("DISK_CACHE_LAST_FAIL_MS (bounded LRU)")
    class FailCooldownMap {

        @Test
        @DisplayName("stores and retrieves fail timestamps")
        void storeAndRetrieve() {
            VideoCache.DISK_CACHE_LAST_FAIL_MS.clear();
            String hash = "test-hash-1";
            long ts = System.currentTimeMillis();
            VideoCache.DISK_CACHE_LAST_FAIL_MS.put(hash, ts);

            Long retrieved = VideoCache.DISK_CACHE_LAST_FAIL_MS.get(hash);
            assertNotNull(retrieved);
            assertEquals(ts, retrieved);
        }

        @Test
        @DisplayName("removes entries on remove()")
        void removeEntry() {
            VideoCache.DISK_CACHE_LAST_FAIL_MS.clear();
            String hash = "test-hash-2";
            VideoCache.DISK_CACHE_LAST_FAIL_MS.put(hash, System.currentTimeMillis());
            VideoCache.DISK_CACHE_LAST_FAIL_MS.remove(hash);

            assertNull(VideoCache.DISK_CACHE_LAST_FAIL_MS.get(hash));
        }

        @Test
        @DisplayName("evicts oldest when exceeding max capacity (64)")
        void evictsAtCapacity() {
            VideoCache.DISK_CACHE_LAST_FAIL_MS.clear();

            // Fill to exactly 64 entries
            for (int i = 0; i < 64; i++) {
                VideoCache.DISK_CACHE_LAST_FAIL_MS.put("hash-" + i, System.currentTimeMillis());
            }
            assertEquals(64, VideoCache.DISK_CACHE_LAST_FAIL_MS.size());

            // Access first entry to make it most-recently-used
            VideoCache.DISK_CACHE_LAST_FAIL_MS.get("hash-0");

            // Add one more — should evict the least-recently-used
            VideoCache.DISK_CACHE_LAST_FAIL_MS.put("hash-64", System.currentTimeMillis());

            // Size should still be 64 (eldest evicted)
            assertEquals(64, VideoCache.DISK_CACHE_LAST_FAIL_MS.size());

            // hash-0 was accessed, so it should still be present.
            // The LRU LinkedHashMap with accessOrder=true evicts the
            // least recently *accessed* entry, not the least recently *inserted*.
            // Since we accessed hash-0, it should survive. The eldest
            // (least recently accessed) would be hash-1.
            assertNotNull(VideoCache.DISK_CACHE_LAST_FAIL_MS.get("hash-0"));
        }
    }

    // ─── CacheInfo record ─────────────────────────────────────────────

    @Nested
    @DisplayName("CacheInfo")
    class CacheInfoTest {

        @Test
        @DisplayName("stores all fields correctly")
        void storesFields() {
            VideoCache.CacheInfo info = new VideoCache.CacheInfo(
                    Path.of("/tmp/cache"), 5_242_880L, 3, 1_073_741_824L
            );
            assertEquals(Path.of("/tmp/cache"), info.cacheDir());
            assertEquals(5_242_880L, info.cacheSizeBytes());
            assertEquals(3, info.fileCount());
            assertEquals(1_073_741_824L, info.freeSpaceBytes());
        }

        @Test
        @DisplayName("cacheSizeMb converts bytes to MB")
        void cacheSizeMb() {
            VideoCache.CacheInfo info = new VideoCache.CacheInfo(
                    Path.of("/tmp"), 5_242_880L, 1, 0L
            );
            assertEquals(5L, info.cacheSizeMb());
        }

        @Test
        @DisplayName("freeSpaceMb converts bytes to MB")
        void freeSpaceMb() {
            VideoCache.CacheInfo info = new VideoCache.CacheInfo(
                    Path.of("/tmp"), 0L, 0, 1_073_741_824L
            );
            assertEquals(1024L, info.freeSpaceMb());
        }

        @Test
        @DisplayName("freeSpaceGb converts bytes to GB")
        void freeSpaceGb() {
            VideoCache.CacheInfo info = new VideoCache.CacheInfo(
                    Path.of("/tmp"), 0L, 0, 1_073_741_824L
            );
            assertEquals(1L, info.freeSpaceGb());
        }
    }

    // ─── CacheResult record ───────────────────────────────────────────

    @Nested
    @DisplayName("CacheResult")
    class CacheResultTest {

        @Test
        @DisplayName("stores path and content type")
        void storesFields() {
            Path p = Path.of("/tmp/cache/abc.mp4");
            VideoCache.CacheResult result = new VideoCache.CacheResult(p, "video/mp4");
            assertEquals(p, result.path());
            assertEquals("video/mp4", result.contentType());
        }

        @Test
        @DisplayName("allows null content type")
        void nullContentType() {
            VideoCache.CacheResult result = new VideoCache.CacheResult(
                    Path.of("/tmp/cache/abc.bin"), null);
            assertNull(result.contentType());
        }
    }

    // ─── StreamPolicy integration ─────────────────────────────────────

    @Nested
    @DisplayName("StreamPolicy integration with VideoCache")
    class StreamPolicyIntegration {

        @Test
        @DisplayName("CACHE mode when streaming disabled")
        void cacheWhenStreamingDisabled() {
            UrlResolver.ProbeResult pr = new UrlResolver.ProbeResult(
                    "https://example.com/v.mp4", "video/mp4", true, true, null, 206, 1000L);
            StreamPolicy.Decision d = StreamPolicy.evaluate(pr, "https://example.com/v.mp4", false);
            assertEquals(StreamPolicy.Mode.CACHE, d.mode());
        }

        @Test
        @DisplayName("STREAM mode when Range supported and streaming enabled")
        void streamWhenRangeSupported() {
            UrlResolver.ProbeResult pr = new UrlResolver.ProbeResult(
                    "https://example.com/v.mp4", "video/mp4", true, true, null, 206, 1000L);
            StreamPolicy.Decision d = StreamPolicy.evaluate(pr, "https://example.com/v.mp4", true);
            assertEquals(StreamPolicy.Mode.STREAM, d.mode());
            assertTrue(d.stream());
            assertTrue(d.avoidsFullCache());
        }

        @Test
        @DisplayName("PROGRESSIVE mode when Range not supported")
        void progressiveWhenNoRange() {
            UrlResolver.ProbeResult pr = new UrlResolver.ProbeResult(
                    "https://example.com/v.mp4", "video/mp4", false, true, null, 200, 1000L);
            StreamPolicy.Decision d = StreamPolicy.evaluate(pr, "https://example.com/v.mp4", true);
            assertEquals(StreamPolicy.Mode.PROGRESSIVE, d.mode());
            assertTrue(d.avoidsFullCache());
            assertFalse(d.stream());
        }

        @Test
        @DisplayName("CACHE mode for non-video content type")
        void cacheForNonVideo() {
            UrlResolver.ProbeResult pr = new UrlResolver.ProbeResult(
                    "https://example.com/page", "text/html", true, true, null, 200, 1000L);
            StreamPolicy.Decision d = StreamPolicy.evaluate(pr, "https://example.com/page", true);
            assertEquals(StreamPolicy.Mode.CACHE, d.mode());
        }

        @Test
        @DisplayName("CACHE mode when probe result is null")
        void cacheForNullProbe() {
            StreamPolicy.Decision d = StreamPolicy.evaluate(null, "https://example.com/v.mp4", true);
            assertEquals(StreamPolicy.Mode.CACHE, d.mode());
        }

        @Test
        @DisplayName("CACHE mode for Dropbox download URLs")
        void cacheForDropbox() {
            UrlResolver.ProbeResult pr = new UrlResolver.ProbeResult(
                    "https://www.dropbox.com/s/abc/file?dl=1", "video/mp4", true, true, null, 206, 1000L);
            StreamPolicy.Decision d = StreamPolicy.evaluate(pr, "https://www.dropbox.com/s/abc/file?dl=1", true);
            assertEquals(StreamPolicy.Mode.CACHE, d.mode());
        }

        @Test
        @DisplayName("CACHE mode when Content-Disposition present")
        void cacheForContentDisposition() {
            UrlResolver.ProbeResult pr = new UrlResolver.ProbeResult(
                    "https://example.com/v.mp4", "video/mp4", true, true,
                    "attachment; filename=\"v.mp4\"", 206, 1000L);
            StreamPolicy.Decision d = StreamPolicy.evaluate(pr, "https://example.com/v.mp4", true);
            assertEquals(StreamPolicy.Mode.CACHE, d.mode());
        }
    }
}
