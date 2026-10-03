package org.sawiq.collins.mc.playback;

import org.sawiq.collins.client.media.MediaDescriptor;
import org.sawiq.collins.client.resolve.QualityPolicy;
import org.sawiq.collins.client.resolve.ResolverChain;
import org.sawiq.collins.domain.screen.ScreenId;
import org.sawiq.collins.mc.audio.AudioPump;

/**
 * What a {@link ScreenPlayer} needs from the rest of the client, gathered so players stay independent of the
 * connection and of Minecraft's singletons.
 */
public interface PlayerContext {

    ResolverChain resolver();

    AudioPump audio();

    QualityPolicy quality();

    MediaDescriptor.NetworkSettings network();

    MediaDescriptor.HardwareDecode hardwareDecode();

    /** Server-side quality cap, 0 for none. */
    int serverMaxHeight();

    /** Player's own quality cap, 0 for none. */
    int playerMaxHeight();

    /** Player's language, for example {@code ru}. */
    String language();

    /** Server time now, from the clock estimate (or local time for personal screens). */
    long serverNowMs();

    /** Player volume for screens, 0–1 (master × jukebox × Collins slider). */
    float volume();

    /** Called once per media when its duration becomes known and the server does not know it yet. */
    void reportDuration(ScreenId screen, String mediaUrl, long durationMs);
}
