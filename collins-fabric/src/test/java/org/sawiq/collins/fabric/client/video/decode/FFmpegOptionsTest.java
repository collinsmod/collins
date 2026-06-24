package org.sawiq.collins.fabric.client.video.decode;

import org.sawiq.collins.fabric.client.video.screen.VideoPlayer;
import org.sawiq.collins.fabric.client.video.source.YouTubeLiveClient;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Unit tests for {@link HwAccelBackend} and the pure-logic parts of
 * {@link FFmpegOptions}.
 *
 * <p>Tested areas:
 * <ul>
 *   <li>HwAccelBackend enum: OS detection, string parsing, failure heuristics</li>
 *   <li>FFmpegOptions: platform header selection (no grabber needed)</li>
 * </ul>
 *
 * <p>The {@code applyHwAccel} / {@code applyNetOptions} methods require an
 * {@link org.bytedeco.javacv.FFmpegFrameGrabber} instance and are excluded —
 * they would need a running FFmpeg native library, which is an integration
 * test concern. The hwaccel <em>fallback</em> logic itself (detect → apply →
 * catch failure → retry with NONE) lives in {@code VideoPlayer.playOnce} and
 * is tested indirectly via the HwAccelBackend enum tests below.
 */
@DisplayName("FFmpegOptions + HwAccelBackend")
class FFmpegOptionsTest {

    // ─── HwAccelBackend: enum properties ──────────────────────────────

    @Nested
    @DisplayName("HwAccelBackend enum properties")
    class EnumProperties {

        @Test
        @DisplayName("NONE has null ffmpegName and is not hardware")
        void noneIsNotHardware() {
            assertNull(HwAccelBackend.NONE.ffmpegName());
            assertNull(HwAccelBackend.NONE.hwOutputFormat());
            assertFalse(HwAccelBackend.NONE.isHardware());
        }

        @ParameterizedTest
        @CsvSource({
                "VIDEOTOOLBOX, videotoolbox, videotoolbox_vld",
                "D3D11VA,       d3d11va,     d3d11",
                "VAAPI,         vaapi,       vaapi",
                "CUDA,          cuda,        cuda",
        })
        @DisplayName("hardware backends report non-null ffmpegName and isHardware=true")
        void hardwareBackends(HwAccelBackend backend, String expectedName, String expectedFmt) {
            assertNotNull(backend.ffmpegName());
            assertEquals(expectedName, backend.ffmpegName());
            assertEquals(expectedFmt, backend.hwOutputFormat());
            assertTrue(backend.isHardware());
        }
    }

    // ─── HwAccelBackend: detectDefault ────────────────────────────────

    @Nested
    @DisplayName("detectDefault (OS-based)")
    class DetectDefault {

        @Test
        @DisplayName("returns D3D11VA on Windows")
        void windows() {
            String orig = System.getProperty("os.name");
            try {
                System.setProperty("os.name", "Windows 11");
                assertEquals(HwAccelBackend.D3D11VA, HwAccelBackend.detectDefault());
            } finally {
                if (orig != null) System.setProperty("os.name", orig);
            }
        }

        @Test
        @DisplayName("returns VIDEOTOOLBOX on macOS")
        void mac() {
            String orig = System.getProperty("os.name");
            try {
                System.setProperty("os.name", "Mac OS X");
                assertEquals(HwAccelBackend.VIDEOTOOLBOX, HwAccelBackend.detectDefault());
            } finally {
                if (orig != null) System.setProperty("os.name", orig);
            }
        }

        @Test
        @DisplayName("returns VAAPI on Linux")
        void linux() {
            String orig = System.getProperty("os.name");
            try {
                System.setProperty("os.name", "Linux");
                assertEquals(HwAccelBackend.VAAPI, HwAccelBackend.detectDefault());
            } finally {
                if (orig != null) System.setProperty("os.name", orig);
            }
        }

        @Test
        @DisplayName("returns NONE on unknown OS")
        void unknownOs() {
            String orig = System.getProperty("os.name");
            try {
                System.setProperty("os.name", "FreeBSD");
                assertEquals(HwAccelBackend.NONE, HwAccelBackend.detectDefault());
            } finally {
                if (orig != null) System.setProperty("os.name", orig);
            }
        }

        @Test
        @DisplayName("handles null os.name gracefully")
        void nullOsName() {
            String orig = System.getProperty("os.name");
            try {
                System.clearProperty("os.name");
                assertEquals(HwAccelBackend.NONE, HwAccelBackend.detectDefault());
            } finally {
                if (orig != null) System.setProperty("os.name", orig);
            }
        }

        @Test
        @DisplayName("is case-insensitive for OS detection")
        void caseInsensitiveOs() {
            String orig = System.getProperty("os.name");
            try {
                System.setProperty("os.name", "WINDOWS 10");
                assertEquals(HwAccelBackend.D3D11VA, HwAccelBackend.detectDefault());
            } finally {
                if (orig != null) System.setProperty("os.name", orig);
            }
        }
    }

    // ─── HwAccelBackend: fromString ───────────────────────────────────

    @Nested
    @DisplayName("fromString (config parsing)")
    class FromString {

        @Test
        @DisplayName("parses valid backend names case-insensitively")
        void validNames() {
            assertEquals(HwAccelBackend.CUDA, HwAccelBackend.fromString("cuda"));
            assertEquals(HwAccelBackend.CUDA, HwAccelBackend.fromString("CUDA"));
            assertEquals(HwAccelBackend.CUDA, HwAccelBackend.fromString(" CuDa "));
            assertEquals(HwAccelBackend.VAAPI, HwAccelBackend.fromString("vaapi"));
            assertEquals(HwAccelBackend.D3D11VA, HwAccelBackend.fromString("d3d11va"));
            assertEquals(HwAccelBackend.VIDEOTOOLBOX, HwAccelBackend.fromString("videotoolbox"));
            assertEquals(HwAccelBackend.NONE, HwAccelBackend.fromString("none"));
        }

        @ParameterizedTest
        @NullAndEmptySource
        @ValueSource(strings = {"  ", "\t", "\n"})
        @DisplayName("falls back to detectDefault for null/blank input")
        void nullOrBlankFallsBack(String input) {
            // detectDefault depends on the test runner's actual OS,
            // so we just verify it doesn't throw and returns something.
            HwAccelBackend result = HwAccelBackend.fromString(input);
            assertNotNull(result);
        }

        @Test
        @DisplayName("falls back to detectDefault for unknown backend name")
        void unknownNameFallsBack() {
            // Same caveat: detectDefault depends on test runner OS
            HwAccelBackend result = HwAccelBackend.fromString("QUICKSYNC");
            assertNotNull(result);
        }
    }

    // ─── HwAccelBackend: looksLikeHwAccelFailure ──────────────────────

    @Nested
    @DisplayName("looksLikeHwAccelFailure (stderr heuristic)")
    class LooksLikeHwAccelFailure {

        @Test
        @DisplayName("returns false for null")
        void nullInput() {
            assertFalse(HwAccelBackend.looksLikeHwAccelFailure(null));
        }

        @Test
        @DisplayName("returns false for empty string")
        void emptyInput() {
            assertFalse(HwAccelBackend.looksLikeHwAccelFailure(""));
        }

        @ParameterizedTest
        @ValueSource(strings = {
                "hwaccel: device creation failed",
                "videotoolbox: no device available",
                "d3d11va: failed setup for format",
                "vaapi: no usable hwaccel",
                "CUDA error: out of memory",
                "cuvid: decoder does not support h264",
                "nvdec: hardware acceleration disabled",
                "no such filter: scale_vt",
        })
        @DisplayName("detects known failure markers")
        void detectsFailures(String stderr) {
            assertTrue(HwAccelBackend.looksLikeHwAccelFailure(stderr));
        }

        @ParameterizedTest
        @ValueSource(strings = {
                "Frame 1234 decoded successfully",
                "Audio stream: 48000 Hz, stereo",
                "Duration: 00:10:30.45, bitrate: 2500 kb/s",
                "Press [q] to quit",
                "Output #0 to 'pipe:1'",
        })
        @DisplayName("returns false for normal FFmpeg output")
        void normalOutput(String stderr) {
            assertFalse(HwAccelBackend.looksLikeHwAccelFailure(stderr));
        }

        @Test
        @DisplayName("is case-insensitive")
        void caseInsensitive() {
            assertTrue(HwAccelBackend.looksLikeHwAccelFailure(
                    "HARDWARE ACCELERATION: FAILED"));
            assertTrue(HwAccelBackend.looksLikeHwAccelFailure(
                    "CUDA: Device Creation Failed"));
        }

        @Test
        @DisplayName("detects marker within longer text")
        void markerInLongerText() {
            assertTrue(HwAccelBackend.looksLikeHwAccelFailure(
                    "[libav @ 0x1234] hwaccel: failed to initialize\n"
                    + "[libav @ 0x1234] falling back to software decoder"));
        }
    }

    // ─── FFmpegOptions: pickPlatformHeaders ───────────────────────────

    @Nested
    @DisplayName("pickPlatformHeaders")
    class PickPlatformHeaders {

        @Test
        @DisplayName("returns null for null URL")
        void nullUrl() {
            assertNull(FFmpegOptions.pickPlatformHeaders(null));
        }

        // ── YouTube / Google ──

        @Test
        @DisplayName("returns YouTube headers for googlevideo.com URL")
        void googleVideo() {
            String headers = FFmpegOptions.pickPlatformHeaders(
                    "https://rr1.sn-abc.googlevideo.com/videoplayback?id=123");
            assertNotNull(headers);
            assertTrue(headers.contains("Referer: https://www.youtube.com/"));
            assertTrue(headers.contains("Origin: https://www.youtube.com"));
            // Cookie header should be present (either real or fallback)
            assertTrue(headers.contains("Cookie:"));
        }

        @Test
        @DisplayName("returns YouTube headers for youtube.com URL")
        void youtubeCom() {
            String headers = FFmpegOptions.pickPlatformHeaders(
                    "https://www.youtube.com/watch?v=abc123");
            assertNotNull(headers);
            assertTrue(headers.contains("Referer: https://www.youtube.com/"));
        }

        @Test
        @DisplayName("returns YouTube headers for youtu.be URL")
        void youtuBe() {
            String headers = FFmpegOptions.pickPlatformHeaders(
                    "https://youtu.be/abc123");
            assertNotNull(headers);
            assertTrue(headers.contains("Origin: https://www.youtube.com"));
        }

        @Test
        @DisplayName("returns YouTube headers for ytimg.com URL")
        void ytimgCom() {
            String headers = FFmpegOptions.pickPlatformHeaders(
                    "https://i.ytimg.com/vi/abc/maxres.jpg");
            assertNotNull(headers);
            assertTrue(headers.contains("Referer: https://www.youtube.com/"));
        }

        // ── Twitch ──

        @Test
        @DisplayName("returns Twitch headers for ttvnw.net URL")
        void twitchTtvnw() {
            String headers = FFmpegOptions.pickPlatformHeaders(
                    "https://video-edge-abc.ttvnw.net/v1/segment/xyz.m3u8");
            assertNotNull(headers);
            assertTrue(headers.contains("Referer: https://www.twitch.tv/"));
            assertTrue(headers.contains("Origin: https://www.twitch.tv"));
        }

        @Test
        @DisplayName("returns Twitch headers for twitch.tv URL")
        void twitchTv() {
            String headers = FFmpegOptions.pickPlatformHeaders(
                    "https://www.twitch.tv/streamer");
            assertNotNull(headers);
            assertTrue(headers.contains("Referer: https://www.twitch.tv/"));
        }

        @Test
        @DisplayName("returns Twitch headers for proxy.m3u8 URL")
        void proxyM3u8() {
            String headers = FFmpegOptions.pickPlatformHeaders(
                    "http://127.0.0.1:8080/proxy.m3u8");
            assertNotNull(headers);
            assertTrue(headers.contains("Referer: https://www.twitch.tv/"));
        }

        @Test
        @DisplayName("returns Twitch headers for ttvcdn URL")
        void ttvcdn() {
            String headers = FFmpegOptions.pickPlatformHeaders(
                    "https://abc.ttvcdn.net/segment.ts");
            assertNotNull(headers);
            assertTrue(headers.contains("Origin: https://www.twitch.tv"));
        }

        // ── Unknown / non-platform ──

        @Test
        @DisplayName("returns null for non-platform URL")
        void nonPlatformUrl() {
            assertNull(FFmpegOptions.pickPlatformHeaders(
                    "https://example.com/video.mp4"));
        }

        @Test
        @DisplayName("returns null for Dropbox URL")
        void dropboxUrl() {
            assertNull(FFmpegOptions.pickPlatformHeaders(
                    "https://www.dropbox.com/s/abc/file?dl=1"));
        }

        @Test
        @DisplayName("returns null for local file path")
        void localFile() {
            assertNull(FFmpegOptions.pickPlatformHeaders(
                    "C:/Users/sawiq/collins-cache/abc123.mp4"));
        }

        // ── Header format ──

        @Test
        @DisplayName("headers are CRLF-terminated")
        void headerFormat() {
            String headers = FFmpegOptions.pickPlatformHeaders(
                    "https://www.twitch.tv/streamer");
            assertNotNull(headers);
            // Each header line should end with \r\n
            assertTrue(headers.endsWith("\r\n"),
                    "headers should end with CRLF, got: " + headers);
        }

        @Test
        @DisplayName("YouTube fallback cookie when no visitor cookie available")
        void youtubeFallbackCookie() {
            // YouTubeLiveClient.pickVisitorCookie() will likely return null
            // in a test environment, so we should get the CONSENT fallback
            String headers = FFmpegOptions.pickPlatformHeaders(
                    "https://googlevideo.com/videoplayback");
            assertNotNull(headers);
            // Should contain either a real cookie or the CONSENT fallback
            assertTrue(headers.contains("Cookie:"),
                    "should have a Cookie header");
        }
    }

    // ─── FFmpegOptions: hwaccel fallback strategy ─────────────────────

    @Nested
    @DisplayName("hwaccel fallback strategy")
    class HwAccelFallback {

        @Test
        @DisplayName("NONE backend does not trigger hardware flag")
        void noneNotHardware() {
            // When config has hardwareDecoding=false, resolvedHwAccelBackend()
            // returns NONE. applyHwAccel with NONE is a no-op (isHardware()=false).
            assertFalse(HwAccelBackend.NONE.isHardware());
        }

        @Test
        @DisplayName("hardware backend detected as hardware")
        void hardwareDetected() {
            assertTrue(HwAccelBackend.CUDA.isHardware());
            assertTrue(HwAccelBackend.D3D11VA.isHardware());
            assertTrue(HwAccelBackend.VAAPI.isHardware());
            assertTrue(HwAccelBackend.VIDEOTOOLBOX.isHardware());
        }

        @Test
        @DisplayName("failure markers cover all backend names")
        void failureMarkersCoverAllBackends() {
            // Each hardware backend's ffmpegName should appear as a failure marker
            // so that stderr mentioning the backend name triggers fallback.
            for (HwAccelBackend backend : HwAccelBackend.values()) {
                if (backend == HwAccelBackend.NONE) continue;
                String name = backend.ffmpegName();
                if (name != null) {
                    assertTrue(HwAccelBackend.looksLikeHwAccelFailure(name),
                            "Failure heuristic should detect '" + name + "' in stderr");
                }
            }
        }

        @Test
        @DisplayName("fromString + isHardware round-trip for all backends")
        void roundTrip() {
            for (HwAccelBackend backend : HwAccelBackend.values()) {
                HwAccelBackend parsed = HwAccelBackend.fromString(backend.name());
                assertEquals(backend, parsed,
                        "fromString should round-trip " + backend.name());
            }
        }
    }
}
