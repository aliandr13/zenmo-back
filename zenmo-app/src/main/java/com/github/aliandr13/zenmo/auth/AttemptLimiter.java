package com.github.aliandr13.zenmo.auth;

import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import com.github.benmanes.caffeine.cache.Ticker;
import java.time.Duration;

/**
 * Counts attempts per key in fixed windows, in memory. A key's window starts with its first attempt; refused attempts
 * don't extend it.
 */
class AttemptLimiter {

    /** Bounds the memory an attacker with many keys can use. */
    private static final int MAX_KEYS = 100_000;

    private final int limit;
    private final long windowNanos;
    private final Ticker ticker;
    private final Cache<String, Window> windows;

    AttemptLimiter(int limit, Duration window, Ticker ticker) {
        this.limit = limit;
        this.windowNanos = window.toNanos();
        this.ticker = ticker;
        // The expiry only frees memory: every write restarts it, so tryAcquire checks the window's start itself.
        this.windows = Caffeine.newBuilder()
                .maximumSize(MAX_KEYS)
                .expireAfterWrite(window)
                .ticker(ticker)
                .build();
    }

    /**
     * Takes one attempt of the key if any is left (atomic, so parallel attempts can't exceed the limit).
     *
     * @return {@link Duration#ZERO} when taken, otherwise the time until the window ends
     */
    Duration tryAcquire(String key) {
        long now = ticker.read();
        boolean[] acquired = {false};
        Window window = windows.asMap().compute(key, (k, current) -> {
            if (current == null || now - current.startNanos() >= windowNanos) {
                acquired[0] = true;
                return new Window(now, 1);
            }
            if (current.count() >= limit) {
                return current;
            }
            acquired[0] = true;
            return new Window(current.startNanos(), current.count() + 1);
        });
        return acquired[0] ? Duration.ZERO : Duration.ofNanos(windowNanos - (now - window.startNanos()));
    }

    /**
     * Gives back one attempt that shouldn't count.
     */
    void release(String key) {
        windows.asMap().computeIfPresent(key, (k, current) ->
                current.count() == 1 ? null : new Window(current.startNanos(), current.count() - 1));
    }

    /**
     * Forgets all attempts of the key.
     */
    void reset(String key) {
        windows.invalidate(key);
    }

    private record Window(long startNanos, int count) {
    }
}
