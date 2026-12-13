package com.throttlelink.ratelimit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.throttlelink.support.MutableClock;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class FixedWindowRateLimiterTest {

    private static final long T0 = MutableClock.DEFAULT_START; // aligned to a 1s window boundary

    private static FixedWindowRateLimiter limiter(int limit, MutableClock clock) {
        return new FixedWindowRateLimiter(new RateLimitRule(limit, 1000), clock);
    }

    @Test
    @DisplayName("boundary: exactly `limit` requests pass, the next one is denied")
    void boundary() {
        MutableClock clock = new MutableClock(T0);
        FixedWindowRateLimiter l = limiter(3, clock);
        assertTrue(l.tryAcquire("k"));
        assertTrue(l.tryAcquire("k"));
        assertTrue(l.tryAcquire("k"));
        assertFalse(l.tryAcquire("k"));
    }

    @Test
    @DisplayName("window rollover: the counter resets when the next aligned window starts")
    void rollover() {
        MutableClock clock = new MutableClock(T0);
        FixedWindowRateLimiter l = limiter(2, clock);
        assertTrue(l.tryAcquire("k"));
        assertTrue(l.tryAcquire("k"));
        assertFalse(l.tryAcquire("k"));

        clock.advance(999);
        assertFalse(l.tryAcquire("k"), "still inside the same window at +999ms");
        clock.advance(1);
        assertTrue(l.tryAcquire("k"), "new window at +1000ms");
        assertTrue(l.tryAcquire("k"));
        assertFalse(l.tryAcquire("k"));
    }

    @Test
    @DisplayName("windows are aligned to the clock, not to the first request")
    void windowsAreAligned() {
        MutableClock clock = new MutableClock(T0 + 900); // first request near the end of a window
        FixedWindowRateLimiter l = limiter(1, clock);
        assertTrue(l.tryAcquire("k"));
        assertFalse(l.tryAcquire("k"));
        clock.advance(100); // crosses the boundary after only 100ms
        assertTrue(l.tryAcquire("k"));
    }

    @Test
    @DisplayName("known weakness: a burst straddling the boundary can reach 2x the limit")
    void boundaryBurstDoublesTheLimit() {
        MutableClock clock = new MutableClock(T0 + 999);
        FixedWindowRateLimiter l = limiter(5, clock);
        for (int i = 0; i < 5; i++) {
            assertTrue(l.tryAcquire("k"), "end of window, request " + i);
        }
        clock.advance(1);
        for (int i = 0; i < 5; i++) {
            assertTrue(l.tryAcquire("k"), "start of next window, request " + i);
        }
        assertFalse(l.tryAcquire("k"));
    }

    @Test
    @DisplayName("retryAfter is the time left in the current window")
    void retryAfterIsTimeToWindowEnd() {
        MutableClock clock = new MutableClock(T0);
        FixedWindowRateLimiter l = limiter(2, clock);
        l.tryAcquire("k");
        l.tryAcquire("k");
        clock.advance(300);
        RateLimitResult denied = l.acquire("k");
        assertFalse(denied.allowed());
        assertEquals(700, denied.retryAfterMs());
    }

    @Test
    @DisplayName("steady traffic below the limit is never rejected")
    void steadyTrafficBelowLimit() {
        MutableClock clock = new MutableClock(T0);
        FixedWindowRateLimiter l = limiter(10, clock);
        for (int i = 0; i < 200; i++) { // 1 request per 200ms = 5 per window
            assertTrue(l.tryAcquire("k"), "request " + i);
            clock.advance(200);
        }
    }
}
