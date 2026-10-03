package org.sawiq.collins.server.net;

import org.sawiq.collins.domain.access.Actor;

/**
 * One connected player as seen by the platform-neutral network code.
 *
 * <p>Platforms call into {@link ServerNetwork} on a thread where reading the player's position is safe (the main
 * thread on Paper and mod servers, the owning region thread on Folia). {@link #send(byte[])} must be callable
 * from any thread.
 */
public interface PlayerHandle extends Actor {

    String dimension();

    double x();

    double y();

    double z();

    /** Sends one encoded Collins packet on the Collins channel. */
    void send(byte[] packet);
}
