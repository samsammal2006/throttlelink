package com.throttlelink.ratelimit;

/**
 * A keyed rate limiter. Implementations are thread-safe.
 * This package deliberately has no dependency on Spring or any other framework.
 */
public interface RateLimiter {

    /** Consumes one permit for {@code key} if available and reports the outcome. */
    RateLimitResult acquire(String key);

    /** Convenience wrapper: {@code acquire(key).allowed()}. */
    default boolean tryAcquire(String key) {
        return acquire(key).allowed();
    }

    /** The rule this limiter enforces. */
    RateLimitRule rule();

    /** Number of keys currently holding state (useful for monitoring and tests). */
    int trackedKeys();

    /**
     * Removes state of keys that have been idle long enough that dropping them is
     * indistinguishable from never having seen them.
     *
     * @return number of keys removed
     */
    int evictIdleKeys();
}
