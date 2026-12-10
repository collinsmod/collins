package org.sawiq.collins.server.net;

import java.util.Optional;
import org.sawiq.collins.domain.screen.ScreenId;
import org.sawiq.collins.protocol.model.ClientCapabilities;

/** Per-player protocol state. Mutated only under the session's own monitor. */
final class PlayerSession {

    private final PlayerHandle player;
    private final RateLimiter actionLimiter;
    /** Cheap requests a normal client sends a few times a minute: clock pings, editor opens, hellos. */
    private final RateLimiter requestLimiter;
    /** Full snapshots cost the server a packet per 128 screens; a client needs one now and then. */
    private final RateLimiter resyncLimiter;
    private final RateLimiter reportLimiter;
    private boolean muted;
    private int protocolVersion = -1;
    private String locale = "en_us";
    private ClientCapabilities capabilities;
    private String knownDimension;
    private ScreenId openEditor;
    private int malformedPackets;

    PlayerSession(PlayerHandle player, int actionsPerTenSeconds, long nowMs) {
        this.player = player;
        this.actionLimiter = new RateLimiter(actionsPerTenSeconds, nowMs);
        this.requestLimiter = new RateLimiter(30, nowMs);
        this.resyncLimiter = new RateLimiter(3, nowMs);
        this.reportLimiter = new RateLimiter(10, nowMs);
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

    synchronized boolean tryRequest(long nowMs) {
        return requestLimiter.tryAcquire(nowMs);
    }

    synchronized boolean tryResync(long nowMs) {
        return resyncLimiter.tryAcquire(nowMs);
    }

    synchronized boolean tryReport(long nowMs) {
        return reportLimiter.tryAcquire(nowMs);
    }

    /** Counts a bad packet; past 20 the client is ignored until it reconnects. True when that just happened. */
    synchronized boolean recordMalformed() {
        if (muted) {
            return false;
        }
        muted = ++malformedPackets > 20;
        return muted;
    }

    synchronized boolean isMuted() {
        return muted;
    }
}
