package com.throttlelink.ratelimit;

import java.time.Clock;
import java.util.Objects;

/** Factory that maps an {@link Algorithm} to its {@link RateLimiter} implementation. */
public final class RateLimiters {

    /** Default soft cap on tracked keys per limiter. */
    public static final int DEFAULT_MAX_KEYS = 100_000;

    private RateLimiters() {
    }

    public static RateLimiter create(Algorithm algorithm, RateLimitRule rule, Clock clock) {
        return create(algorithm, rule, clock, DEFAULT_MAX_KEYS);
    }

    public static RateLimiter create(Algorithm algorithm, RateLimitRule rule, Clock clock, int maxKeys) {
        Objects.requireNonNull(algorithm, "algorithm");
        return switch (algorithm) {
            case FIXED_WINDOW -> new FixedWindowRateLimiter(rule, clock, maxKeys);
            case SLIDING_WINDOW_LOG -> new SlidingWindowLogRateLimiter(rule, clock, maxKeys);
            case SLIDING_WINDOW_COUNTER -> new SlidingWindowCounterRateLimiter(rule, clock, maxKeys);
            case TOKEN_BUCKET -> new TokenBucketRateLimiter(rule, clock, maxKeys);
        };
    }
}
