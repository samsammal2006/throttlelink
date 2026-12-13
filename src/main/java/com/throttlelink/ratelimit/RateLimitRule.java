package com.throttlelink.ratelimit;

import java.time.Duration;

/**
 * A limit expressed as "at most {@code limit} requests per {@code windowMs} milliseconds".
 * For the token bucket this means: capacity = {@code limit}, refill rate = {@code limit / windowMs}.
 */
public record RateLimitRule(int limit, long windowMs) {

    public RateLimitRule {
        if (limit < 1) {
            throw new IllegalArgumentException("limit must be >= 1, was " + limit);
        }
        if (windowMs < 1) {
            throw new IllegalArgumentException("windowMs must be >= 1, was " + windowMs);
        }
    }

    public static RateLimitRule of(int limit, Duration window) {
        return new RateLimitRule(limit, window.toMillis());
    }
}
