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

    /** Time base of {@code screen}'s timeline now: estimated server time, or local time for personal screens. */
    long nowMs(org.sawiq.collins.protocol.model.ScreenState screen);

    /** Player volume for screens, 0–1 (master × jukebox × Collins slider). */
    float volume();

    /** How much the world blocks sound between two points, 0 (clear) to 1. */
    double occlusion(double[] from, double[] to);

    /**
     * Whether {@code screen} is one of the player's personal screens showing exactly this file, checked against
     * the local store rather than anything a server sent.
     */
    boolean mayOpenLocalFile(org.sawiq.collins.protocol.model.ScreenState screen);

    /** Called once per media when its duration becomes known and the server does not know it yet. */
    void reportDuration(ScreenId screen, String mediaUrl, long durationMs);
}
