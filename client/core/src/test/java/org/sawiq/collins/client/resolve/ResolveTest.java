package org.sawiq.collins.client.resolve;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.net.URI;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.sawiq.collins.client.resolve.platform.RuTubeResolver;
import org.sawiq.collins.client.resolve.platform.TwitchResolver;
import org.sawiq.collins.client.resolve.platform.VkResolver;

class ResolveTest {

    private static final String MASTER = """
            #EXTM3U
            #EXT-X-MEDIA:TYPE=AUDIO,GROUP-ID="aud",LANGUAGE="en",NAME="English",DEFAULT=YES,URI="audio/en.m3u8"
            #EXT-X-MEDIA:TYPE=AUDIO,GROUP-ID="aud",LANGUAGE="ru",NAME="Русский",URI="audio/ru.m3u8"
            #EXT-X-STREAM-INF:BANDWIDTH=800000,RESOLUTION=640x360,CODECS="avc1.4d401e,mp4a.40.2",AUDIO="aud"
            360/index.m3u8
            #EXT-X-STREAM-INF:BANDWIDTH=2500000,RESOLUTION=1280x720,FRAME-RATE=30.000,CODECS="avc1.64001f,mp4a.40.2",AUDIO="aud"
            720/index.m3u8
            #EXT-X-STREAM-INF:BANDWIDTH=5000000,RESOLUTION=1920x1080,CODECS="avc1.640028,mp4a.40.2",AUDIO="aud"
            https://cdn.example/1080/index.m3u8
            """;

    @Test
    void masterPlaylistVariantsAndAudioAreParsed() {
        ResolvedMedia media = HlsMasterPlaylist.parse("test", "t", "https://host.example/live/master.m3u8", MASTER, Map.of());

        assertEquals(3, media.videos().size());
        assertEquals("https://host.example/live/720/index.m3u8", media.videos().get(1).url());
        assertEquals(720, media.videos().get(1).height());
        assertEquals("h264", media.videos().get(1).codec());
        assertFalse(media.videos().get(0).hasAudio());
        assertEquals("https://cdn.example/1080/index.m3u8", media.videos().get(2).url());
        assertEquals(List.of("en", "ru"), media.audios().stream().map(ResolvedMedia.AudioTrack::language).toList());
    }

    @Test
    void qualityPolicyRespectsTargetAndLanguage() {
        ResolvedMedia media = HlsMasterPlaylist.parse("test", "t", "https://host.example/master.m3u8", MASTER, Map.of());
        QualityPolicy policy = new QualityPolicy(Set.of());

        QualityPolicy.Choice choice = policy.choose(media, 720, "ru").orElseThrow();

        assertEquals(720, choice.video().height());
        assertEquals("ru", choice.audio().orElseThrow().language());
        assertEquals(360, policy.choose(media, 200, "en").orElseThrow().video().height());
    }

    @Test
    void targetHeightFollowsScreenSizeAndCaps() {
        assertEquals(720, QualityPolicy.targetHeight(300, 0, 0));
        assertEquals(1080, QualityPolicy.targetHeight(800, 0, 0));
        assertEquals(1440, QualityPolicy.targetHeight(900, 0, 0));
        assertEquals(360, QualityPolicy.targetHeight(300, 360, 0));
        assertEquals(720, QualityPolicy.targetHeight(900, 720, 0));
        assertEquals(480, QualityPolicy.targetHeight(2000, 720, 480));
    }

    @Test
    void platformUrlsAreRecognised() {
        assertTrue(new VkResolver().canResolve(URI.create("https://vk.com/video-22822305_456239018")));
        assertTrue(new VkResolver().canResolve(URI.create("https://vkvideo.ru/video-1_2?list=x")));
        assertTrue(new VkResolver().canResolve(URI.create("https://vk.com/video_ext.php?oid=-1&id=2&hash=abc")));
        assertFalse(new VkResolver().canResolve(URI.create("https://vk.com/feed")));
        assertTrue(new RuTubeResolver().canResolve(URI.create("https://rutube.ru/video/0123456789abcdef0123456789abcdef/")));
        assertTrue(new TwitchResolver().canResolve(URI.create("https://www.twitch.tv/somechannel")));
        assertTrue(new TwitchResolver().canResolve(URI.create("https://www.twitch.tv/videos/123456")));
        assertFalse(new TwitchResolver().canResolve(URI.create("https://www.twitch.tv/directory/game/x")));
    }
}
