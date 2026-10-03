package org.sawiq.collins.client.resolve.platform;

import java.io.IOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.sawiq.collins.client.media.MediaException;
import org.sawiq.collins.client.resolve.HlsResolution;
import org.sawiq.collins.client.resolve.HttpFetcher;
import org.sawiq.collins.client.resolve.MediaResolver;
import org.sawiq.collins.client.resolve.ResolvedMedia;
import org.schabi.newpipe.extractor.NewPipe;
import org.schabi.newpipe.extractor.ServiceList;
import org.schabi.newpipe.extractor.downloader.Downloader;
import org.schabi.newpipe.extractor.downloader.Request;
import org.schabi.newpipe.extractor.downloader.Response;
import org.schabi.newpipe.extractor.exceptions.ExtractionException;
import org.schabi.newpipe.extractor.stream.AudioStream;
import org.schabi.newpipe.extractor.stream.AudioTrackType;
import org.schabi.newpipe.extractor.stream.DeliveryMethod;
import org.schabi.newpipe.extractor.stream.StreamInfo;
import org.schabi.newpipe.extractor.stream.StreamType;
import org.schabi.newpipe.extractor.stream.VideoStream;

/**
 * YouTube videos, shorts and live streams through NewPipeExtractor, in-process and without yt-dlp.
 *
 * <p>Regular videos come as separate video-only and audio formats; the engine opens both in one session.
 * Live streams use YouTube's HLS manifest. NewPipe's own HTTP requests go through the given {@link HttpFetcher},
 * so they share the player's proxy and the native network policy.
 */
public final class YouTubeResolver implements MediaResolver {

    /** googlevideo links expire after about six hours; resolve again well before that. */
    private static final long URL_LIFETIME_MS = 5 * 60 * 60 * 1000L;

    private static final Object INIT_LOCK = new Object();
    private static volatile FetcherDownloader downloader;

    @Override
    public String platform() {
        return "youtube";
    }

    @Override
    public boolean canResolve(URI uri) {
        String host = uri.getHost() == null ? "" : uri.getHost().toLowerCase(Locale.ROOT);
        return host.equals("youtu.be") || host.equals("youtube.com") || host.endsWith(".youtube.com")
                || host.equals("youtube-nocookie.com") || host.endsWith(".youtube-nocookie.com");
    }

    @Override
    public ResolvedMedia resolve(URI uri, HttpFetcher http) throws MediaException {
        ensureInitialized(http);
        StreamInfo info;
        try {
            info = StreamInfo.getInfo(ServiceList.YouTube, uri.toString());
        } catch (ExtractionException e) {
            throw new MediaException("YouTube refused this video: " + e.getMessage(), e);
        } catch (IOException e) {
            throw new MediaException("YouTube did not answer: " + e.getMessage(), e);
        }
        String title = info.getName();
        Map<String, String> headers = Map.of("Referer", "https://www.youtube.com/", "Origin", "https://www.youtube.com");
        boolean live = info.getStreamType() == StreamType.LIVE_STREAM || info.getStreamType() == StreamType.AUDIO_LIVE_STREAM;
        if (live && info.getHlsUrl() != null && !info.getHlsUrl().isEmpty()) {
            ResolvedMedia hls = HlsResolution.resolve(platform(), info.getHlsUrl(), title, headers, http);
            return new ResolvedMedia(platform(), title, 0, true, hls.videos(), hls.audios(), headers,
                    System.currentTimeMillis() + URL_LIFETIME_MS);
        }
        List<ResolvedMedia.VideoTrack> videos = new ArrayList<>();
        for (VideoStream stream : info.getVideoOnlyStreams()) {
            if (isProgressive(stream.getDeliveryMethod(), stream.isUrl())) {
                videos.add(new ResolvedMedia.VideoTrack(stream.getContent(), stream.getWidth(), stream.getHeight(),
                        stream.getFps(), codecFamily(stream.getCodec()), stream.getBitrate(), false, ""));
            }
        }
        for (VideoStream stream : info.getVideoStreams()) {
            if (isProgressive(stream.getDeliveryMethod(), stream.isUrl())) {
                videos.add(new ResolvedMedia.VideoTrack(stream.getContent(), stream.getWidth(), stream.getHeight(),
                        stream.getFps(), codecFamily(stream.getCodec()), stream.getBitrate(), true, ""));
            }
        }
        List<ResolvedMedia.AudioTrack> audios = new ArrayList<>();
        for (AudioStream stream : info.getAudioStreams()) {
            if (isProgressive(stream.getDeliveryMethod(), stream.isUrl())) {
                Locale locale = stream.getAudioLocale();
                boolean original = stream.getAudioTrackType() == null || stream.getAudioTrackType() == AudioTrackType.ORIGINAL;
                audios.add(new ResolvedMedia.AudioTrack(stream.getContent(), audioCodec(stream.getCodec()),
                        stream.getAverageBitrate() * 1000L, locale == null ? "" : locale.toLanguageTag(), original, ""));
            }
        }
        if (videos.isEmpty() && audios.isEmpty()) {
            throw new MediaException("YouTube returned no playable formats for this video");
        }
        return new ResolvedMedia(platform(), title, info.getDuration() * 1000, false, videos, audios, headers,
                System.currentTimeMillis() + URL_LIFETIME_MS);
    }

    private static boolean isProgressive(DeliveryMethod method, boolean isUrl) {
        return isUrl && (method == null || method == DeliveryMethod.PROGRESSIVE_HTTP);
    }

    /** {@code avc1.640028} → h264, {@code vp09…}/{@code vp9} → vp9, {@code av01…} → av1. */
    static String codecFamily(String codec) {
        String lower = codec == null ? "" : codec.toLowerCase(Locale.ROOT);
        if (lower.startsWith("avc")) {
            return "h264";
        }
        if (lower.startsWith("vp9") || lower.startsWith("vp09")) {
            return "vp9";
        }
        if (lower.startsWith("av01")) {
            return "av1";
        }
        if (lower.startsWith("hev") || lower.startsWith("hvc")) {
            return "hevc";
        }
        return lower;
    }

    private static String audioCodec(String codec) {
        String lower = codec == null ? "" : codec.toLowerCase(Locale.ROOT);
        return lower.startsWith("mp4a") ? "aac" : lower.startsWith("opus") ? "opus" : lower;
    }

    private static void ensureInitialized(HttpFetcher http) {
        FetcherDownloader current = downloader;
        if (current != null) {
            current.http = http;
            return;
        }
        synchronized (INIT_LOCK) {
            if (downloader == null) {
                FetcherDownloader created = new FetcherDownloader(http);
                NewPipe.init(created);
                downloader = created;
            } else {
                downloader.http = http;
            }
        }
    }

    /** Adapts NewPipe's downloader to {@link HttpFetcher}. NewPipe keeps it globally, so the fetcher is swappable. */
    private static final class FetcherDownloader extends Downloader {
        private volatile HttpFetcher http;

        FetcherDownloader(HttpFetcher http) {
            this.http = http;
        }

        @Override
        public Response execute(Request request) throws IOException {
            Map<String, String> headers = new HashMap<>();
            request.headers().forEach((name, values) -> {
                if (!values.isEmpty()) {
                    headers.put(name, String.join(", ", values));
                }
            });
            byte[] data = request.dataToSend();
            String body = data == null ? null : new String(data, StandardCharsets.UTF_8);
            HttpFetcher.Request fetch = body == null
                    ? HttpFetcher.Request.get(request.url(), headers)
                    : HttpFetcher.Request.post(request.url(), headers, body);
            HttpFetcher.Response response = http.fetch(fetch);
            return new Response(response.status(), "", Map.of(), response.body(), response.finalUrl());
        }
    }
}
