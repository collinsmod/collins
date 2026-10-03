package org.sawiq.collins.client.invite;

import java.util.Objects;
import org.sawiq.collins.domain.screen.ScreenBounds;

/**
 * A "watch together" invitation posted in chat on servers without Collins.
 *
 * @param inviteId     random id so the same invite is shown once
 * @param url          media link, validated again by the receiver
 * @param dimension    dimension key of the screen
 * @param bounds       where the screen is
 * @param positionMs   media position at {@code sentAtSeconds}
 * @param paused       whether the inviter's playback was paused
 * @param sentAtSeconds Unix time the invite was created, used to catch up
 */
public record Invite(long inviteId, String url, String dimension, ScreenBounds bounds, long positionMs, boolean paused,
                     long sentAtSeconds) {

    public Invite {
        Objects.requireNonNull(url, "url");
        Objects.requireNonNull(dimension, "dimension");
        Objects.requireNonNull(bounds, "bounds");
    }

    /** Position the receiver should start at, given the current Unix time in milliseconds. */
    public long positionAt(long nowMs) {
        if (paused) {
            return positionMs;
        }
        return Math.max(0, positionMs + (nowMs - sentAtSeconds * 1000));
    }
}
