package com.throttlelink.ratelimit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.throttlelink.support.MutableClock;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class SlidingWindowCounterRateLimiterTest {

    private static final long T0 = MutableClock.DEFAULT_START;

    private static SlidingWindowCounterRateLimiter limiter(int limit, MutableClock clock) {
        return new SlidingWindowCounterRateLimiter(new RateLimitRule(limit, 1000), clock);
    }

    private static int countAllowed(RateLimiter l, String key, int attempts) {
        int allowed = 0;
        for (int i = 0; i < attempts; i++) {
            if (l.tryAcquire(key)) {
                allowed++;
            }
        }
        return allowed;
    }

    @Test
    @DisplayName("boundary: exactly `limit` requests in a fresh window")
    void boundary() {
        MutableClock clock = new MutableClock(T0);
        SlidingWindowCounterRateLimiter l = limiter(10, clock);
        assertEquals(10, countAllowed(l, "k", 50));
    }

    @Test
    @DisplayName("the previous window is weighted by how much of it still overlaps the sliding window")
    void weightedEstimate() {
        MutableClock clock = new MutableClock(T0);
        SlidingWindowCounterRateLimiter l = limiter(10, clock);
        assertEquals(10, countAllowed(l, "k", 10));

        clock.advance(1000); // start of the next window: previous counts 100%
        assertEquals(0, countAllowed(l, "k", 10));

        clock.advance(500); // halfway: previous counts 50% => 5 slots free
        assertEquals(5, countAllowed(l, "k", 10));
    }

    @Test
    @DisplayName("no boundary burst: the scenario that fools a fixed window is rejected")
    void noBoundaryBurst() {
        MutableClock clock = new MutableClock(T0 + 900);
        SlidingWindowCounterRateLimiter l = limiter(10, clock);
        assertEquals(10, countAllowed(l, "k", 10));
        clock.advance(100); // next window begins
        assertEquals(0, countAllowed(l, "k", 10));
    }

    @Test
    @DisplayName("window rollover: history older than one full window is forgotten")
    void skippedWindowsForgetHistory() {
        MutableClock clock = new MutableClock(T0);
        SlidingWindowCounterRateLimiter l = limiter(10, clock);
        assertEquals(10, countAllowed(l, "k", 10));
        clock.advance(2500);
        assertEquals(10, countAllowed(l, "k", 20));
    }

    @Test
    @DisplayName("retryAfter is exact for a limiter that was exhausted at the start of a window")
    void retryAfterIsExact() {
        MutableClock clock = new MutableClock(T0);
        SlidingWindowCounterRateLimiter l = limiter(10, clock);
        assertEquals(10, countAllowed(l, "k", 10));
        clock.advance(100);
        RateLimitResult denied = l.acquire("k");
        assertFalse(denied.allowed());
        assertEquals(1000, denied.retryAfterMs(), "admitted again at T0+1100 when the estimate drops to 9");

        clock.advance(999);
        assertFalse(l.tryAcquire("k"));
        clock.advance(1);
        assertTrue(l.tryAcquire("k"));
    }

    @Test
    @DisplayName("steady traffic at the limit is admitted, burst traffic is not")
    void burstVersusSteady() {
        MutableClock clock = new MutableClock(T0);
        SlidingWindowCounterRateLimiter l = limiter(10, clock);
        for (int i = 0; i < 100; i++) { // 1 request per 200ms = 5 per second, half the limit
            assertTrue(l.tryAcquire("steady"), "request " + i);
            clock.advance(200);
        }
        assertEquals(10, countAllowed(l, "burst", 100));
    }

    @Test
    @DisplayName("remaining reports the budget left in the sliding window")
    void remaining() {
        MutableClock clock = new MutableClock(T0);
        SlidingWindowCounterRateLimiter l = limiter(10, clock);
        assertEquals(9, l.acquire("k").remaining());
        assertEquals(8, l.acquire("k").remaining());
    }
}
