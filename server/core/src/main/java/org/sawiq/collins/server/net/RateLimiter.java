package org.sawiq.collins.server.net;

/** Token bucket refilling {@code capacity} tokens every ten seconds. Not thread-safe; one per player session. */
final class RateLimiter {

    private static final long WINDOW_MS = 10_000;

    private final int capacity;
    private double tokens;
    private long lastRefillMs;

    RateLimiter(int capacity, long nowMs) {
        this.capacity = capacity;
        this.tokens = capacity;
        this.lastRefillMs = nowMs;
    }

    boolean tryAcquire(long nowMs) {
        long elapsed = Math.max(0, nowMs - lastRefillMs);
        tokens = Math.min(capacity, tokens + elapsed * (double) capacity / WINDOW_MS);
        lastRefillMs = nowMs;
        if (tokens < 1) {
            return false;
        }
        tokens -= 1;
        return true;
    }
}
