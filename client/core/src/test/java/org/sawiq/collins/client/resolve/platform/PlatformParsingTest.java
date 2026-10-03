package org.sawiq.collins.client.resolve.platform;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.google.gson.JsonParser;
import org.junit.jupiter.api.Test;

class PlatformParsingTest {

    @Test
    void vkPayloadYieldsPlayerParams() {
        String body = """
                {"payload":[0,["title","<div></div>","js",{"lang":{},"player":{"type":"html5","params":[{
                "md_title":"Тест","duration":84,"hls":"https://vkvd.okcdn.ru/video.m3u8?x=1",
                "url480":"https://vkvd.okcdn.ru/v.mp4?type=2"}]}}]]}
                """;

        var params = VkResolver.playerParams(body).orElseThrow();

        assertEquals("Тест", params.get("md_title").getAsString());
        assertTrue(VkResolver.playerParams("""
                {"payload":[0,["An error occurred"]]}
                """).isEmpty());
        assertTrue(VkResolver.playerParams("not json").isEmpty());
    }

    @Test
    void rutubeOptionsPointToThePlaylist() {
        var options = JsonParser.parseString("""
                {"video_balancer":{"m3u8":"https://bl.rutube.ru/route/x.m3u8"}}
                """).getAsJsonObject();
        var live = JsonParser.parseString("""
                {"live_streams":{"hls":[{"url":"https://live.rutube.ru/l.m3u8"}]}}
                """).getAsJsonObject();

        assertEquals("https://bl.rutube.ru/route/x.m3u8", RuTubeResolver.playlistUrl(options).orElseThrow());
        assertEquals("https://live.rutube.ru/l.m3u8", RuTubeResolver.playlistUrl(live).orElseThrow());
    }

    @Test
    void vkIdsComeFromEveryUrlShape() {
        assertEquals("-22822305_456239018", VkResolver.videoId(java.net.URI.create("https://vk.com/video-22822305_456239018")).orElseThrow());
        assertEquals("-1_2", VkResolver.videoId(java.net.URI.create("https://vk.com/video_ext.php?oid=-1&id=2&hash=abc")).orElseThrow());
        assertEquals("5_6", VkResolver.videoId(java.net.URI.create("https://vk.com/feed?z=video5_6")).orElseThrow());
    }
}
