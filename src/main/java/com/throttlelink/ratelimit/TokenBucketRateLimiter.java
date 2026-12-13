package com.throttlelink.ratelimit;

import java.time.Clock;

/**
 * Token bucket: a bucket of capacity {@code limit} starts full and refills continuously at
 * {@code limit / windowMs} tokens per millisecond. Each request takes one token.
 *
 * <p>Allows an immediate burst of up to {@code limit} requests, then settles to the steady refill rate.
 * Constant memory per key (a double and a long). Tokens are fractional, so refill is smooth rather than stepwise.
 */
public final class TokenBucketRateLimiter extends AbstractKeyedRateLimiter<TokenBucketRateLimiter.State> {

    private static final double EPS = 1e-9;

    static final class State extends KeyState {
        double tokens;
        long lastRefillMs;
    }

    public TokenBucketRateLimiter(RateLimitRule rule, Clock clock) {
        this(rule, clock, RateLimiters.DEFAULT_MAX_KEYS);
    }

    public TokenBucketRateLimiter(RateLimitRule rule, Clock clock, int maxKeys) {
        super(rule, clock, maxKeys);
    }

    @Override
    protected State newState(long nowMs) {
        State s = new State();
        s.tokens = limit;
        s.lastRefillMs = nowMs;
        s.lastAccessMs = nowMs;
        return s;
    }

    @Override
    protected RateLimitResult decide(State s, long now) {
        long elapsed = Math.max(0L, now - s.lastRefillMs); // tolerate a clock that steps backwards
        if (elapsed > 0) {
            s.tokens = Math.min(limit, s.tokens + elapsed * (double) limit / windowMs);
        }
        s.lastRefillMs = Math.max(s.lastRefillMs, now);

        if (s.tokens >= 1.0 - EPS) {
            s.tokens = Math.max(0.0, s.tokens - 1.0);
            int remaining = (int) Math.floor(s.tokens + EPS);
            return RateLimitResult.permit(limit, remaining, millisToRefill(s.tokens, limit));
        }
        long retry = millisToRefill(s.tokens, 1.0);
        return RateLimitResult.deny(limit, retry, millisToRefill(s.tokens, limit));
    }

    /** Milliseconds until the bucket holds {@code target} tokens. */
    private long millisToRefill(double tokens, double target) {
        double missing = target - tokens;
        if (missing <= EPS) {
            return 0L;
        }
        return Math.max(1L, (long) Math.ceil(missing * windowMs / limit - EPS));
    }
}
