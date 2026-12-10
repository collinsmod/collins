package org.sawiq.collins.client.media;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Optional;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.lwjgl.system.MemoryUtil;
import org.sawiq.collins.client.resolve.HttpFetcher;

/**
 * Java → JNI → Rust → libav, the way the game uses it, against a local HTTP server with range support.
 * Skipped when the native engine or the test clip (created by the Rust tests) is missing.
 */
class NativeMediaIntegrationTest {

    private static HttpServer server;
    private static String baseUrl;

    @BeforeAll
    static void startServer() throws IOException {
        Path clip = Path.of(System.getProperty("java.io.tmpdir"), "collins-test-clip.webm");
        assumeTrue(Files.exists(clip), "run `cargo test` in native/ first to create the test clip");
        byte[] bytes = Files.readAllBytes(clip);
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/clip.webm", exchange -> {
            String range = exchange.getRequestHeaders().getFirst("Range");
            int start = 0;
            int end = bytes.length - 1;
            if (range != null && range.startsWith("bytes=")) {
                String[] parts = range.substring(6).split("-", 2);
                start = Integer.parseInt(parts[0]);
                if (parts.length > 1 && !parts[1].isEmpty()) {
                    end = Math.min(end, Integer.parseInt(parts[1]));
                }
                exchange.getResponseHeaders().add("Content-Range", "bytes " + start + "-" + end + "/" + bytes.length);
                exchange.sendResponseHeaders(206, end - start + 1L);
            } else {
                exchange.sendResponseHeaders(200, bytes.length);
            }
            try (OutputStream out = exchange.getResponseBody()) {
                out.write(bytes, start, end - start + 1);
            } catch (IOException ignored) {
                // The engine closes connections it no longer needs.
            }
        });
        server.createContext("/hello.txt", exchange -> {
            byte[] body = "привет".getBytes(java.nio.charset.StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(200, body.length);
            try (OutputStream out = exchange.getResponseBody()) {
                out.write(body);
            }
        });
        server.start();
        baseUrl = "http://127.0.0.1:" + server.getAddress().getPort();
    }

    @AfterAll
    static void stopServer() {
        if (server != null) {
            server.stop(0);
        }
    }

    private static void loadNatives(Path cache) {
        NativeLibrary.Status status = NativeLibrary.load(cache);
        assumeTrue(status.loaded(), "native engine unavailable: " + status.reason());
    }

    private static MediaDescriptor descriptor() {
        return new MediaDescriptor(MediaDescriptor.Track.of(baseUrl + "/clip.webm"), null, 0,
                MediaDescriptor.HardwareDecode.NEVER, true, new MediaDescriptor.NetworkSettings("", true, true), null);
    }

    @Test
    void playsAndSeeksThroughJni(@TempDir Path cache) throws Exception {
        loadNatives(cache);
        try (MediaSession session = MediaSession.open(descriptor())) {
            long deadline = System.currentTimeMillis() + 10_000;
            while (session.state() == MediaSession.State.OPENING && System.currentTimeMillis() < deadline) {
                Thread.sleep(5);
            }
            assertEquals(MediaSession.State.READY, session.state(), session.error());
            MediaSession.Info info = session.info();
            assertEquals(320, info.width());
            assertTrue(info.hasAudio());

            Optional<MediaSession.VideoFrame> first = session.acquireFrame(0);
            assertTrue(first.isPresent());
            assertTrue(first.get().planes()[0] != 0 && first.get().strides()[0] >= 320);

            session.seek(2_000_000);
            Optional<MediaSession.VideoFrame> afterSeek = Optional.empty();
            while (afterSeek.isEmpty() && System.currentTimeMillis() < deadline) {
                afterSeek = session.acquireFrame(2_000_000);
                Thread.sleep(2);
            }
            assertTrue(afterSeek.orElseThrow().ptsUs() >= 1_980_000);

            long pcm = MemoryUtil.nmemAlloc(4800L * 2);
            try {
                int frames = 0;
                while (frames == 0 && System.currentTimeMillis() < deadline) {
                    frames = session.readAudio(pcm, 4800);
                    Thread.sleep(2);
                }
                assertTrue(frames > 0);
                assertTrue(session.lastAudioPtsUs() >= 1_980_000);
            } finally {
                MemoryUtil.nmemFree(pcm);
            }
        }
    }

    @Test
    void privateAddressesAreBlockedByDefault(@TempDir Path cache) throws Exception {
        loadNatives(cache);
        MediaDescriptor blocked = new MediaDescriptor(MediaDescriptor.Track.of(baseUrl + "/clip.webm"), null, 0,
                MediaDescriptor.HardwareDecode.NEVER, true, new MediaDescriptor.NetworkSettings("", true, false), null);
        try (MediaSession session = MediaSession.open(blocked)) {
            long deadline = System.currentTimeMillis() + 10_000;
            while (session.state() == MediaSession.State.OPENING && System.currentTimeMillis() < deadline) {
                Thread.sleep(5);
            }
            assertEquals(MediaSession.State.FAILED, session.state());
        }
    }

    @Test
    void localFilesOpenOnlyWhenAllowed(@TempDir Path cache) throws Exception {
        loadNatives(cache);
        Path clip = Path.of(System.getProperty("java.io.tmpdir"), "collins-test-clip.webm");
        MediaDescriptor.Track file = MediaDescriptor.Track.of("file:" + clip.toAbsolutePath());
        MediaDescriptor.NetworkSettings network = MediaDescriptor.NetworkSettings.DIRECT;
        assertEquals(MediaSession.State.FAILED, settle(new MediaDescriptor(file, null, 0,
                MediaDescriptor.HardwareDecode.NEVER, true, network, null)));
        assertEquals(MediaSession.State.READY, settle(new MediaDescriptor(file, null, 0,
                MediaDescriptor.HardwareDecode.NEVER, true, network.withFiles(), null)));
    }

    private static MediaSession.State settle(MediaDescriptor descriptor) throws Exception {
        try (MediaSession session = MediaSession.open(descriptor)) {
            long deadline = System.currentTimeMillis() + 10_000;
            while (session.state() == MediaSession.State.OPENING && System.currentTimeMillis() < deadline) {
                Thread.sleep(5);
            }
            return session.state();
        }
    }

    @Test
    void resolverHttpGoesThroughTheNativeStack(@TempDir Path cache) throws Exception {
        loadNatives(cache);
        NativeHttpFetcher http = new NativeHttpFetcher(new MediaDescriptor.NetworkSettings("", true, true));

        HttpFetcher.Response response = http.fetch(HttpFetcher.Request.get(baseUrl + "/hello.txt", java.util.Map.of()));

        assertEquals(200, response.status());
        assertEquals("привет", response.body());
    }
}
