package com.throttlelink.ratelimit;

import java.time.Clock;

/**
 * Fixed window counter: time is cut into aligned windows of {@code windowMs}; each key has one counter per window.
 *
 * <p>Cheapest option (two longs per key). Weakness: a client can send {@code limit} requests at the very end of one
 * window and {@code limit} more at the start of the next, i.e. up to 2x the limit within a short interval.
 */
public final class FixedWindowRateLimiter extends AbstractKeyedRateLimiter<FixedWindowRateLimiter.State> {

    static final class State extends KeyState {
        long windowStart;
        int count;
    }

    public FixedWindowRateLimiter(RateLimitRule rule, Clock clock) {
        this(rule, clock, RateLimiters.DEFAULT_MAX_KEYS);
    }

    public FixedWindowRateLimiter(RateLimitRule rule, Clock clock, int maxKeys) {
        super(rule, clock, maxKeys);
    }

    @Override
    protected State newState(long nowMs) {
        State s = new State();
        s.windowStart = nowMs - Math.floorMod(nowMs, windowMs);
        s.lastAccessMs = nowMs;
        return s;
    }

    @Override
    protected RateLimitResult decide(State s, long now) {
        long start = now - Math.floorMod(now, windowMs);
        if (start != s.windowStart) {
            s.windowStart = start;
            s.count = 0;
        }
        long resetIn = s.windowStart + windowMs - now;
        if (s.count < limit) {
            s.count++;
            return RateLimitResult.permit(limit, limit - s.count, resetIn);
        }
        return RateLimitResult.deny(limit, resetIn, resetIn);
    }
}
