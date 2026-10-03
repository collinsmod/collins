package org.sawiq.collins.client.media;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.net.URI;
import java.nio.file.Path;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.junit.jupiter.api.io.TempDir;
import org.sawiq.collins.client.resolve.QualityPolicy;
import org.sawiq.collins.client.resolve.ResolvedMedia;
import org.sawiq.collins.client.resolve.MediaResolver;
import org.sawiq.collins.client.resolve.platform.VkResolver;
import org.sawiq.collins.client.resolve.platform.YouTubeResolver;

/** Hits real platforms; run with {@code -Dcollins.liveTests=true}. Results depend on the network and the platform. */
@EnabledIfSystemProperty(named = "collins.liveTests", matches = "true")
class LiveResolverTest {

    @Test
    void vkVideoResolvesAndPlays(@TempDir Path cache) throws Exception {
        resolveAndPlay(cache, new VkResolver(), "https://vk.com/video-22822305_456239018");
    }

    @Test
    void youtubeVideoResolvesAndPlays(@TempDir Path cache) throws Exception {
        resolveAndPlay(cache, new YouTubeResolver(), "https://www.youtube.com/watch?v=jNQXAC9IVRw");
    }

    private static void resolveAndPlay(Path cache, MediaResolver resolver, String url) throws Exception {
        NativeLibrary.Status status = NativeLibrary.load(cache);
        assumeTrue(status.loaded(), status.reason());
        NativeHttpFetcher http = new NativeHttpFetcher(MediaDescriptor.NetworkSettings.DIRECT);

        ResolvedMedia media = resolver.resolve(URI.create(url), http);

        assertFalse(media.videos().isEmpty());
        QualityPolicy.Choice choice = new QualityPolicy(Set.of()).choose(media, 480, "ru").orElseThrow();
        MediaDescriptor descriptor = new MediaDescriptor(
                new MediaDescriptor.Track(choice.video().url(), media.headers(), choice.video().format()),
                choice.audio().map(a -> new MediaDescriptor.Track(a.url(), media.headers(), a.format())).orElse(null), 0,
                MediaDescriptor.HardwareDecode.AUTO, true, MediaDescriptor.NetworkSettings.DIRECT, null);
        try (MediaSession session = MediaSession.open(descriptor)) {
            long deadline = System.currentTimeMillis() + 15_000;
            while (session.state() == MediaSession.State.OPENING && System.currentTimeMillis() < deadline) {
                Thread.sleep(10);
            }
            assertEquals(MediaSession.State.READY, session.state(), session.error());
            System.out.println(media.platform() + " '" + media.title() + "': " + media.videos().size() + " variants, opened "
                    + session.info().width() + "x" + session.info().height() + " audio " + session.info().hasAudio());
        }
    }
}
