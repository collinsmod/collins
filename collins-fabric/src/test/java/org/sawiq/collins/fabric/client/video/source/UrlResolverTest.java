package org.sawiq.collins.fabric.client.video.source;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Unit tests for {@link UrlResolver} — pure-logic methods that do not
 * require network access.  The HTTP-dependent methods
 * ({@code probeUrl}, {@code tryResolveUrl}) are excluded; they would
 * need a mock HTTP server and are covered by integration tests.
 */
@DisplayName("UrlResolver")
class UrlResolverTest {

    // ─── stripFragment ────────────────────────────────────────────────

    @Nested
    @DisplayName("stripFragment")
    class StripFragment {

        @Test
        @DisplayName("returns null for null input")
        void nullInput() {
            assertNull(UrlResolver.stripFragment(null));
        }

        @Test
        @DisplayName("returns unchanged when no fragment present")
        void noFragment() {
            assertEquals("https://example.com/video.mp4",
                    UrlResolver.stripFragment("https://example.com/video.mp4"));
        }

        @Test
        @DisplayName("strips fragment from URL with hash")
        void withFragment() {
            assertEquals("https://example.com/video.mp4",
                    UrlResolver.stripFragment("https://example.com/video.mp4#t=30"));
        }

        @Test
        @DisplayName("strips fragment even when query params present")
        void fragmentAfterQuery() {
            assertEquals("https://example.com/v.mp4?token=abc",
                    UrlResolver.stripFragment("https://example.com/v.mp4?token=abc#frag"));
        }

        @Test
        @DisplayName("returns empty prefix when URL is just hash")
        void justHash() {
            assertEquals("", UrlResolver.stripFragment("#frag"));
        }
    }

    // ─── isDropboxDownloadUrl ─────────────────────────────────────────

    @Nested
    @DisplayName("isDropboxDownloadUrl")
    class IsDropboxDownloadUrl {

        @Test
        @DisplayName("returns false for null")
        void nullInput() {
            assertFalse(UrlResolver.isDropboxDownloadUrl(null));
        }

        @ParameterizedTest
        @ValueSource(strings = {
                "https://www.dropbox.com/s/abc/video.mp4?dl=1",
                "https://www.dropbox.com/s/abc/video.mp4?raw=1",
                "https://dl.dropboxusercontent.com/s/abc/video.mp4",
                "https://dl.dropboxusercontent.com/content_link/abc/file",
        })
        @DisplayName("returns true for known Dropbox download URLs")
        void knownDropboxUrls(String url) {
            assertTrue(UrlResolver.isDropboxDownloadUrl(url));
        }

        @ParameterizedTest
        @ValueSource(strings = {
                "https://www.dropbox.com/s/abc/video.mp4?dl=0",
                "https://www.dropbox.com/s/abc/video.mp4",
                "https://example.com/video.mp4",
                "https://youtube.com/watch?v=abc",
                "file:///C:/video.mp4",
        })
        @DisplayName("returns false for non-download Dropbox or other URLs")
        void nonDownloadUrls(String url) {
            assertFalse(UrlResolver.isDropboxDownloadUrl(url));
        }

        @Test
        @DisplayName("is case-insensitive")
        void caseInsensitive() {
            assertTrue(UrlResolver.isDropboxDownloadUrl(
                    "HTTPS://WWW.DROPBOX.COM/S/ABC/VIDEO.MP4?DL=1"));
        }
    }

    // ─── looksLikeDirectVideoUrl ──────────────────────────────────────

    @Nested
    @DisplayName("looksLikeDirectVideoUrl")
    class LooksLikeDirectVideoUrl {

        @Test
        @DisplayName("returns false for null")
        void nullInput() {
            assertFalse(UrlResolver.looksLikeDirectVideoUrl(null));
        }

        @ParameterizedTest
        @ValueSource(strings = {
                "https://example.com/video.mp4",
                "https://example.com/video.webm",
                "https://example.com/video.mkv",
                "https://example.com/video.mov",
                "https://example.com/video.m4v",
                "https://example.com/segment.ts",
        })
        @DisplayName("returns true for direct video extensions")
        void directVideoUrls(String url) {
            assertTrue(UrlResolver.looksLikeDirectVideoUrl(url));
        }

        @ParameterizedTest
        @ValueSource(strings = {
                "https://example.com/video.avi",
                "https://example.com/video.flv",
                "https://example.com/page.html",
                "https://example.com/",
                "https://example.com/no_extension",
        })
        @DisplayName("returns false for non-video or unknown extensions")
        void nonVideoUrls(String url) {
            assertFalse(UrlResolver.looksLikeDirectVideoUrl(url));
        }

        @Test
        @DisplayName("ignores query string when checking extension")
        void ignoresQueryString() {
            assertTrue(UrlResolver.looksLikeDirectVideoUrl(
                    "https://example.com/video.mp4?token=abc&expires=123"));
        }

        @Test
        @DisplayName("is case-insensitive for extension")
        void caseInsensitiveExtension() {
            assertTrue(UrlResolver.looksLikeDirectVideoUrl(
                    "https://example.com/VIDEO.MP4"));
        }
    }

    // ─── readLimitedUtf8 ──────────────────────────────────────────────

    @Nested
    @DisplayName("readLimitedUtf8")
    class ReadLimitedUtf8 {

        @Test
        @DisplayName("returns null for null stream")
        void nullStream() throws Exception {
            assertNull(UrlResolver.readLimitedUtf8(null, 1024));
        }

        @Test
        @DisplayName("reads full content when under limit")
        void underLimit() throws Exception {
            String data = "Hello, World!";
            var in = new ByteArrayInputStream(data.getBytes(StandardCharsets.UTF_8));
            assertEquals(data, UrlResolver.readLimitedUtf8(in, 1024));
        }

        @Test
        @DisplayName("truncates at maxBytes")
        void truncatesAtLimit() throws Exception {
            String data = "0123456789"; // 10 bytes
            var in = new ByteArrayInputStream(data.getBytes(StandardCharsets.UTF_8));
            String result = UrlResolver.readLimitedUtf8(in, 5);
            assertEquals(5, result.length());
            assertEquals("01234", result);
        }

        @Test
        @DisplayName("handles empty stream")
        void emptyStream() throws Exception {
            var in = new ByteArrayInputStream(new byte[0]);
            assertEquals("", UrlResolver.readLimitedUtf8(in, 1024));
        }

        @Test
        @DisplayName("handles multibyte UTF-8 correctly under limit")
        void multibyteUtf8() throws Exception {
            // "€" is 3 bytes in UTF-8
            String data = "€€€"; // 9 bytes
            var in = new ByteArrayInputStream(data.getBytes(StandardCharsets.UTF_8));
            // Limit to 4 bytes — should read "€" (3 bytes) + partial second (1 byte)
            // The method reads bytes, not chars, so it will cut mid-character.
            // The resulting String should still be valid (replacement char for partial).
            String result = UrlResolver.readLimitedUtf8(in, 4);
            assertNotNull(result);
            // First char should be €
            assertEquals('€', result.charAt(0));
        }
    }

    // ─── extractLikelyMediaUrl ────────────────────────────────────────

    @Nested
    @DisplayName("extractLikelyMediaUrl")
    class ExtractLikelyMediaUrl {

        @Test
        @DisplayName("returns null for null input")
        void nullInput() {
            assertNull(UrlResolver.extractLikelyMediaUrl(null));
        }

        @Test
        @DisplayName("returns null for blank input")
        void blankInput() {
            assertNull(UrlResolver.extractLikelyMediaUrl("   "));
        }

        @Test
        @DisplayName("extracts direct .mp4 URL from HTML")
        void extractsMp4() {
            String html = "<html><body><video src=\"https://cdn.example.com/video.mp4\"/></body></html>";
            assertEquals("https://cdn.example.com/video.mp4",
                    UrlResolver.extractLikelyMediaUrl(html));
        }

        @Test
        @DisplayName("extracts .webm URL")
        void extractsWebm() {
            String html = "<source src='https://cdn.example.com/clip.webm'>";
            assertEquals("https://cdn.example.com/clip.webm",
                    UrlResolver.extractLikelyMediaUrl(html));
        }

        @Test
        @DisplayName("extracts Dropbox download URL as fallback")
        void extractsDropboxFallback() {
            String html = "<a href=\"https://www.dropbox.com/s/abc/file?dl=1\">Download</a>";
            assertEquals("https://www.dropbox.com/s/abc/file?dl=1",
                    UrlResolver.extractLikelyMediaUrl(html));
        }

        @Test
        @DisplayName("prefers direct video URL over Dropbox")
        void prefersDirectOverDropbox() {
            String html = "<a href=\"https://www.dropbox.com/s/abc/file?dl=1\">DL</a>"
                    + "<video src=\"https://cdn.example.com/video.mp4\"/>";
            assertEquals("https://cdn.example.com/video.mp4",
                    UrlResolver.extractLikelyMediaUrl(html));
        }

        @Test
        @DisplayName("decodes HTML entities in URL")
        void decodesHtmlEntities() {
            String html = "<source src=\"https://cdn.example.com/v.mp4?token=abc&amp;expires=123\">";
            assertEquals("https://cdn.example.com/v.mp4?token=abc&expires=123",
                    UrlResolver.extractLikelyMediaUrl(html));
        }

        @Test
        @DisplayName("trims trailing punctuation from URL")
        void trimsTrailingPunctuation() {
            String html = "See https://cdn.example.com/video.mp4, for details.";
            assertEquals("https://cdn.example.com/video.mp4",
                    UrlResolver.extractLikelyMediaUrl(html));
        }

        @Test
        @DisplayName("returns null when no media URL found")
        void noMediaUrl() {
            String html = "<html><body><p>No videos here</p></body></html>";
            assertNull(UrlResolver.extractLikelyMediaUrl(html));
        }
    }

    // ─── ProbeResult (data class sanity) ──────────────────────────────

    @Nested
    @DisplayName("ProbeResult")
    class ProbeResultTest {

        @Test
        @DisplayName("stores all fields correctly")
        void storesFields() {
            UrlResolver.ProbeResult pr = new UrlResolver.ProbeResult(
                    "https://example.com/v.mp4",
                    "video/mp4",
                    true,
                    true,
                    "attachment; filename=\"v.mp4\"",
                    206,
                    10_000_000L
            );
            assertEquals("https://example.com/v.mp4", pr.finalUrl);
            assertEquals("video/mp4", pr.contentType);
            assertTrue(pr.supportsRange);
            assertTrue(pr.isHttp);
            assertEquals("attachment; filename=\"v.mp4\"", pr.contentDisposition);
            assertEquals(206, pr.httpCode);
            assertEquals(10_000_000L, pr.contentLength);
        }

        @Test
        @DisplayName("handles null content type and disposition")
        void nullFields() {
            UrlResolver.ProbeResult pr = new UrlResolver.ProbeResult(
                    "https://example.com/v.mp4",
                    null,
                    false,
                    true,
                    null,
                    200,
                    -1L
            );
            assertNull(pr.contentType);
            assertNull(pr.contentDisposition);
            assertFalse(pr.supportsRange);
            assertEquals(-1L, pr.contentLength);
        }
    }
}
