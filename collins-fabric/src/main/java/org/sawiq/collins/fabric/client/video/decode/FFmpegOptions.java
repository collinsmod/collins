package org.sawiq.collins.fabric.client.video.decode;

import org.sawiq.collins.fabric.client.video.screen.VideoPlayer;
import org.sawiq.collins.fabric.client.video.source.StreamPolicy;
import org.sawiq.collins.fabric.client.video.source.TwitchHlsProxy;
import org.sawiq.collins.fabric.client.video.source.YouTubeLiveClient;

import org.bytedeco.javacv.FFmpegFrameGrabber;
import org.sawiq.collins.fabric.client.config.CollinsClientConfig;

import java.util.Locale;

/**
 * Конфигурация FFmpegFrameGrabber: аппаратное ускорение, сетевые опции,
    * платформенные HTTP-заголовки.
 * <p>
 * Извлечён из {@link VideoPlayer} для разделения ответственности: этот класс
 * отвечает только за настройку grabber'а, а не за жизненный цикл воспроизведения.
 */
public final class FFmpegOptions {

    private FFmpegOptions() {
    }

    // ─── Hardware Acceleration ───────────────────────────────────────────

    /**
     * Применяет выбранный аппаратно-ускоренный декодер к FFmpeg grabber.
     * Вызывается до start(), чтобы FFmpeg использовал hwaccel с первого кадра.
     * NONE отключает hwaccel — FFmpeg использует программный декод.
     */
    public static void applyHwAccel(FFmpegFrameGrabber g, HwAccelBackend backend) {
        if (backend == null || !backend.isHardware()) return;
        try {
            g.setOption("hwaccel", backend.ffmpegName());
            g.setOption("hwaccel_output_format", "nv12");
        } catch (Exception ignored) {
        }
    }

    /**
     * Применяет hwaccel из текущей конфигурации клиента.
     */
    public static void applyHwAccel(FFmpegFrameGrabber g) {
        applyHwAccel(g, CollinsClientConfig.get().resolvedHwAccelBackend());
    }

    // ─── Network Options ─────────────────────────────────────────────────

    public static void applyNetOptions(FFmpegFrameGrabber g, String url) {
        applyNetOptions(g, url, false);
    }

    /**
     * Настраивает сетевые параметры FFmpeg grabber: probesize, reconnect,
     * timeout, user-agent, платформенные заголовки и HLS-специфичные опции.
     *
     * @param g          FFmpeg grabber
     * @param url        URL потока (или путь к локальному файлу)
     * @param liveStream true для live HLS (YouTube/Twitch), false для VOD
     */
    public static void applyNetOptions(FFmpegFrameGrabber g, String url, boolean liveStream) {
        boolean isHttp = url != null && (url.startsWith("http://") || url.startsWith("https://"));

        try {
            if (isHttp && liveStream) {
                // Live HLS: keep probesize modest so FFmpeg surfaces failures quickly
                // instead of silently spinning while waiting for 5MB of segments.
                g.setOption("probesize", "1500000");
                g.setOption("analyzeduration", "1500000");
                g.setOption("buffer_size", "8388608");
                // HLS sub-playlists may reference encrypted segments / nested HTTPS;
                // explicitly whitelist the protocols FFmpeg may need.
                g.setOption("protocol_whitelist", "file,crypto,data,http,https,tcp,tls,httpproxy");
                g.setOption("allowed_extensions", "ALL");
                g.setOption("max_reload", "1000");
            } else if (isHttp) {
                // Remote VOD via direct HTTP streaming. The server must
                // support Range requests (checked by StreamPolicy). FFmpeg
                // uses HTTP Range for seeking, so we enable seekable HTTP
                // and keep a generous input buffer to absorb network jitter.
                g.setOption("probesize", "512000");
                g.setOption("analyzeduration", "500000");
                // Larger input buffer for streamed VOD: 16MB absorbs
                // ~15-30s of 720p H.264, enough to ride out most CDN
                // jitter without a visible stall.
                g.setOption("buffer_size", "16777216");
            } else {
                // Local cached files: keep probing minimal - FFmpeg reads headers directly.
                g.setOption("probesize", "256000");
                g.setOption("analyzeduration", "200000");
            }

            if (isHttp) {
                g.setOption("reconnect", "1");
                g.setOption("reconnect_streamed", "1");
                g.setOption("reconnect_delay_max", liveStream ? "2" : "2");
                // For live HLS we DO NOT want reconnect_at_eof: every segment
                // is meant to terminate, and treating that as a fatal "EOF"
                // triggers an infinite reconnect storm on YouTube/Twitch CDNs
                // (they respond to Range:bytes=N- with empty 200/206, which
                // FFmpeg interprets as EOF mid-stream).
                g.setOption("reconnect_at_eof", liveStream ? "0" : "1");
                // Cap the reconnect attempts on broken/EOF connections. With
                // unlimited retries (FFmpeg's default), a single bad segment
                // creates the "Will reconnect at 0 in N second(s)" storm we
                // see in Twitch yt-dlp fallback logs. 3 attempts is enough to
                // ride out a transient hiccup without spinning forever.
                g.setOption("reconnect_max_retries", "3");

                // Live: 5s per network operation. Short enough that stop()
                // unblocks fast (the playback thread's grab() returns within
                // ~5s when stuck on a stalled HLS segment fetch). Long enough
                // that legitimate slow segments don't get killed.
                String timeoutUs = liveStream ? "5000000" : "5000000";
                g.setOption("rw_timeout", timeoutUs);
                g.setOption("timeout", timeoutUs);
                g.setOption("stimeout", timeoutUs);

                g.setOption("user_agent", "Mozilla/5.0 (Windows NT 10.0; Win64; x64) "
                    + "AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0.0.0 Safari/537.36");

                // YouTube/Twitch CDN endpoints frequently 403 requests without
                // a matching Referer/Origin. FFmpeg sends these on every HTTP
                // request including HLS sub-playlists and segments.
                String headers = pickPlatformHeaders(url);
                if (headers != null) {
                    g.setOption("headers", headers);
                }

                g.setOption("seekable", liveStream ? "0" : "1");
                g.setOption("multiple_requests", "1");
                if (liveStream) {
                    boolean ytLive = url != null && url.toLowerCase(Locale.ROOT).contains("googlevideo.com");

                    // Critical: disable Range requests for live HLS segments.
                    // Browsers download full segments with plain GET; YouTube
                    // and Twitch CDNs reply to `Range: bytes=N-` with empty
                    // bodies which FFmpeg loops forever on. Disabling seekable
                    // HTTP forces full-segment GETs and matches browser play.
                    g.setOption("http_seekable", "0");
                    // HTTP keep-alive is host-safe for Twitch (single
                    // ttvnw.net edge per stream) but NOT for YouTube. YT load
                    // balances live segments across rrN-sn-XXX.googlevideo.com
                    // hostnames per request. With http_persistent=1 FFmpeg
                    // tries to reuse a TCP connection from host A for a fetch
                    // to host B and logs an error storm
                    //   "Cannot reuse HTTP connection for different host"
                    //   "keepalive request failed for ..."
                    // Playback works (FFmpeg falls back to fresh conn) but
                    // logs are spammed. Turn off keep-alive on googlevideo,
                    // keep it on for everything else.
                    g.setOption("http_persistent", ytLive ? "0" : "1");

                    // Live edge buffer. -3 (~6-12 s) is fine for Twitch,
                    // which is served from a single ttvnw.net edge per
                    // stream. YouTube live is more jittery: googlevideo
                    // load-balances every segment across rotating
                    // sn-XXX.googlevideo.com hosts, each segment closes
                    // its TCP socket (because http_persistent is off),
                    // and a single TLS handshake spike can starve the
                    // decoder long enough for a visible freeze. -5
                    // (~10-20 s) gives YouTube live enough cushion to
                    // ride those out cleanly.
                    g.setOption("live_start_index", ytLive ? "-5" : "-3");
                    // Allow the demuxer to keep more segments in its memory
                    // window. Default is 1000; bumping ensures we don't lose
                    // already-buffered segments when the master playlist
                    // refreshes. YouTube live rewrites its m3u8 every few
                    // seconds and rotates segment URLs more aggressively
                    // than Twitch, so it benefits from a deeper hold buffer.
                    g.setOption("m3u8_hold_counters", ytLive ? "20" : "10");
                    // YouTube live loses a TCP connection per segment
                    // (no keep-alive) AND has a non-trivial TLS RTT to
                    // googlevideo. The default ffmpeg input buffer
                    // (~500 KB / 5 MB depending on build) drains during
                    // a single mid-stream handshake, the decoder runs
                    // dry, and we see a visible freeze. Bump to 32 MB
                    // for YT (~30-60 s of 720p HLS at typical bitrates),
                    // keep the existing 8 MB elsewhere.
                    if (ytLive) {
                        g.setOption("buffer_size", "33554432");
                    }
                } else {
                    g.setOption("fflags", "nobuffer");
                }
            }
        } catch (Exception ignored) {
        }
    }

    // ─── Platform Headers ────────────────────────────────────────────────

    /**
     * Returns extra HTTP headers (CRLF-separated, trailing CRLF) that should be
     * sent with every FFmpeg HTTP request when fetching a stream from a known
     * platform CDN. Returning {@code null} means no extra headers.
     */
    public static String pickPlatformHeaders(String url) {
        if (url == null) return null;
        String lower = url.toLowerCase(Locale.ROOT);
        if (lower.contains("googlevideo.com") || lower.contains("youtube.com")
            || lower.contains("youtu.be") || lower.contains("ytimg.com")) {
            StringBuilder sb = new StringBuilder()
                .append("Referer: https://www.youtube.com/\r\n")
                .append("Origin: https://www.youtube.com\r\n");
            // googlevideo.com 403s segment fetches when our request lacks the
            // session cookies a browser would send (VISITOR_INFO1_LIVE / YSC /
            // PREF). The watch-page resolver collects them from Set-Cookie.
            String jar = YouTubeLiveClient.pickVisitorCookie();
            if (jar != null && !jar.isBlank()) {
                sb.append("Cookie: ").append(jar).append("\r\n");
            } else {
                sb.append("Cookie: CONSENT=YES+1\r\n");
            }
            return sb.toString();
        }
        if (lower.contains("ttvnw.net") || lower.contains("twitch.tv")
            || lower.contains("ttvcdn") || lower.contains("twitchcdn")
            // TwitchHlsProxy serves the cleaned m3u8 from 127.0.0.1, but the
            // segment URIs inside that m3u8 still point to *.ttvnw.net and
            // FFmpeg uses the same `headers` value for every sub-fetch on the
            // grabber - so we still need Twitch Referer/Origin even when the
            // top-level URL is the proxy.
            || lower.contains("/proxy.m3u8")) {
            return "Referer: https://www.twitch.tv/\r\n"
                + "Origin: https://www.twitch.tv\r\n";
        }
        return null;
    }
}
