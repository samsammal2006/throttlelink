package com.throttlelink.ratelimit;

import java.time.Clock;

/**
 * Sliding window counter (a.k.a. "approximate sliding window"): keeps one counter for the current aligned window
 * and one for the previous window, and estimates the rolling count as
 * {@code previous * (1 - elapsedFractionOfCurrentWindow) + current}.
 *
 * <p>O(1) memory per key and no 2x boundary burst, at the price of an approximation that assumes the previous
 * window's traffic was evenly spread.
 */
public final class SlidingWindowCounterRateLimiter extends AbstractKeyedRateLimiter<SlidingWindowCounterRateLimiter.State> {

    private static final double EPS = 1e-9;

    static final class State extends KeyState {
        long currentStart;
        long current;
        long previous;
    }

    public SlidingWindowCounterRateLimiter(RateLimitRule rule, Clock clock) {
        this(rule, clock, RateLimiters.DEFAULT_MAX_KEYS);
    }

    public SlidingWindowCounterRateLimiter(RateLimitRule rule, Clock clock, int maxKeys) {
        super(rule, clock, maxKeys);
    }

    @Override
    protected State newState(long nowMs) {
        State s = new State();
        s.currentStart = nowMs - Math.floorMod(nowMs, windowMs);
        s.lastAccessMs = nowMs;
        return s;
    }

    @Override
    protected RateLimitResult decide(State s, long now) {
        long start = now - Math.floorMod(now, windowMs);
        if (start != s.currentStart) {
            s.previous = (start - s.currentStart == windowMs) ? s.current : 0L;
            s.current = 0L;
            s.currentStart = start;
        }
        long elapsed = now - start;
        double weight = (double) (windowMs - elapsed) / windowMs;
        double estimated = s.previous * weight + s.current;
        long resetIn = s.currentStart + 2 * windowMs - now; // upper bound: when the current window stops counting

        if (estimated + 1.0 <= limit + EPS) {
            s.current++;
            int remaining = (int) Math.floor(limit - (estimated + 1.0) + EPS);
            return RateLimitResult.permit(limit, remaining, resetIn);
        }
        return RateLimitResult.deny(limit, retryAfter(s, elapsed), resetIn);
    }

    /** Earliest time (ms from now) at which the estimate drops enough to admit one more request. */
    private long retryAfter(State s, long elapsed) {
        double t = Double.NaN; // time since start of the current window
        if (s.previous > 0 && limit - s.current - 1 >= 0) {
            // previous * (1 - t/W) + current + 1 <= limit   =>   t >= W * (1 - (limit - current - 1) / previous)
            double need = windowMs * (1.0 - (limit - s.current - 1.0) / s.previous);
            if (need < windowMs) {
                t = Math.max(need, elapsed);
            }
        }
        if (Double.isNaN(t)) {
            // Not possible inside this window: in the next window "previous" becomes today's "current".
            double u = s.current > 0 ? Math.max(0.0, windowMs * (1.0 - (limit - 1.0) / s.current)) : 0.0;
            t = windowMs + u;
        }
        return Math.max(1L, (long) Math.ceil(t - elapsed));
    }
}
