package org.sawiq.collins.server.net;

import java.util.Optional;
import org.sawiq.collins.domain.screen.ScreenId;
import org.sawiq.collins.protocol.model.ClientCapabilities;

/** Per-player protocol state. Mutated only under the session's own monitor. */
final class PlayerSession {

    private final PlayerHandle player;
    private final RateLimiter actionLimiter;
    private int protocolVersion = -1;
    private String locale = "en_us";
    private ClientCapabilities capabilities;
    private String knownDimension;
    private ScreenId openEditor;
    private int malformedPackets;

    PlayerSession(PlayerHandle player, int actionsPerTenSeconds, long nowMs) {
        this.player = player;
        this.actionLimiter = new RateLimiter(actionsPerTenSeconds, nowMs);
    }

    PlayerHandle player() {
        return player;
    }

    synchronized boolean isReady() {
        return protocolVersion > 0;
    }

    synchronized void accept(int negotiatedVersion, String clientLocale, ClientCapabilities clientCapabilities) {
        this.protocolVersion = negotiatedVersion;
        this.locale = clientLocale;
        this.capabilities = clientCapabilities;
    }

    synchronized String locale() {
        return locale;
    }

    synchronized Optional<ClientCapabilities> capabilities() {
        return Optional.ofNullable(capabilities);
    }

    synchronized String knownDimension() {
        return knownDimension;
    }

    synchronized void knownDimension(String dimension) {
        this.knownDimension = dimension;
    }

    synchronized Optional<ScreenId> openEditor() {
        return Optional.ofNullable(openEditor);
    }

    synchronized void openEditor(ScreenId screen) {
        this.openEditor = screen;
    }

    synchronized boolean tryAction(long nowMs) {
        return actionLimiter.tryAcquire(nowMs);
    }

    /** Counts a bad packet; true once the client should no longer be listened to this session. */
    synchronized boolean recordMalformed() {
        return ++malformedPackets > 20;
    }
}
