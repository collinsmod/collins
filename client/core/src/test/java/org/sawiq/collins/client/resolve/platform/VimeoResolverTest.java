package org.sawiq.collins.client.resolve.platform;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.google.gson.JsonParser;
import java.net.URI;
import org.junit.jupiter.api.Test;

class VimeoResolverTest {

    @Test
    void vimeoLinksGiveIdAndHash() {
        var plain = VimeoResolver.videoRef(URI.create("https://vimeo.com/76979871")).orElseThrow();
        var unlisted = VimeoResolver.videoRef(URI.create("https://vimeo.com/123456789/abcdef1234")).orElseThrow();
        var embed = VimeoResolver.videoRef(URI.create("https://player.vimeo.com/video/123456789?h=abcdef1234")).orElseThrow();

        assertEquals("76979871", plain.id());
        assertNull(plain.hash());
        assertEquals("abcdef1234", unlisted.hash());
        assertEquals("abcdef1234", embed.hash());
        assertFalse(new VimeoResolver().canResolve(URI.create("https://vimeo.com/channels/staffpicks")));
    }

    @Test
    void vimeoConfigPointsToTheDefaultCdn() {
        var config = JsonParser.parseString("""
                {"request":{"files":{"hls":{"default_cdn":"b","cdns":{"a":{"url":"https://a/m.m3u8"},"b":{"url":"https://b/m.m3u8"}}}}}}
                """).getAsJsonObject();

        assertEquals("https://b/m.m3u8", VimeoResolver.hlsUrl(config).orElseThrow());
        assertTrue(VimeoResolver.hlsUrl(JsonParser.parseString("{}").getAsJsonObject()).isEmpty());
    }

    @Test
    void encryptedPlaylistsAreRecognised() {
        assertTrue(VimeoResolver.isEncrypted("""
                #EXTM3U
                #EXT-X-KEY:METHOD=SAMPLE-AES,URI="skd://drm"
                """));
        assertFalse(VimeoResolver.isEncrypted("""
                #EXTM3U
                #EXT-X-MAP:URI="init.mp4"
                #EXTINF:6,
                seg.m4s
                """));
    }
}
