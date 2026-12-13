package com.throttlelink.ratelimit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.throttlelink.support.MutableClock;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class SlidingWindowLogRateLimiterTest {

    private static final long T0 = MutableClock.DEFAULT_START;

    private static SlidingWindowLogRateLimiter limiter(int limit, MutableClock clock) {
        return new SlidingWindowLogRateLimiter(new RateLimitRule(limit, 1000), clock);
    }

    @Test
    @DisplayName("boundary: exactly `limit` requests in any 1s window")
    void boundary() {
        MutableClock clock = new MutableClock(T0);
        SlidingWindowLogRateLimiter l = limiter(3, clock);
        assertTrue(l.tryAcquire("k"));
        assertTrue(l.tryAcquire("k"));
        assertTrue(l.tryAcquire("k"));
        assertFalse(l.tryAcquire("k"));
    }

    @Test
    @DisplayName("no boundary burst: the exact scenario that fools a fixed window is rejected here")
    void noBoundaryBurst() {
        MutableClock clock = new MutableClock(T0 + 999);
        SlidingWindowLogRateLimiter l = limiter(5, clock);
        for (int i = 0; i < 5; i++) {
            assertTrue(l.tryAcquire("k"));
        }
        clock.advance(1); // T0 + 1000: a fixed window would reset here
        RateLimitResult denied = l.acquire("k");
        assertFalse(denied.allowed());
        assertEquals(999, denied.retryAfterMs());

        clock.advance(999); // the five entries are now exactly one window old
        for (int i = 0; i < 5; i++) {
            assertTrue(l.tryAcquire("k"), "request " + i);
        }
        assertFalse(l.tryAcquire("k"));
    }

    @Test
    @DisplayName("the window slides: old requests expire one by one")
    void slidesGradually() {
        MutableClock clock = new MutableClock(T0);
        SlidingWindowLogRateLimiter l = limiter(3, clock);
        assertTrue(l.tryAcquire("k"));            // t = 0
        clock.advance(400);
        assertTrue(l.tryAcquire("k"));            // t = 400
        clock.advance(400);
        assertTrue(l.tryAcquire("k"));            // t = 800
        assertFalse(l.tryAcquire("k"));

        clock.advance(200);                        // t = 1000: the t=0 request expires
        assertTrue(l.tryAcquire("k"));
        RateLimitResult denied = l.acquire("k");
        assertFalse(denied.allowed());
        assertEquals(400, denied.retryAfterMs(), "next expiry is the t=400 request at t=1400");
    }

    @Test
    @DisplayName("denied requests are not recorded, so hammering does not extend the lock-out")
    void deniedRequestsAreNotLogged() {
        MutableClock clock = new MutableClock(T0);
        SlidingWindowLogRateLimiter l = limiter(2, clock);
        assertTrue(l.tryAcquire("k"));
        assertTrue(l.tryAcquire("k"));
        clock.advance(500);
        for (int i = 0; i < 100; i++) {
            assertFalse(l.tryAcquire("k"));
        }
        clock.advance(500); // the two original entries expire
        assertTrue(l.tryAcquire("k"));
    }

    @Test
    @DisplayName("the ring buffer grows up to the limit and survives wrap-around")
    void ringBufferGrowsAndWraps() {
        MutableClock clock = new MutableClock(T0);
        SlidingWindowLogRateLimiter l = limiter(100, clock);
        for (int round = 0; round < 5; round++) {
            for (int i = 0; i < 100; i++) {
                assertTrue(l.tryAcquire("k"), "round " + round + " request " + i);
            }
            assertFalse(l.tryAcquire("k"), "round " + round + " overflow");
            clock.advance(1000);
        }
    }

    @Test
    @DisplayName("burst versus steady traffic")
    void burstVersusSteady() {
        MutableClock clock = new MutableClock(T0);
        SlidingWindowLogRateLimiter l = limiter(10, clock);
        for (int i = 0; i < 10; i++) {
            assertTrue(l.tryAcquire("burst"));
        }
        assertFalse(l.tryAcquire("burst"));

        for (int i = 0; i < 50; i++) { // 1 request per 100ms == exactly the limit
            assertTrue(l.tryAcquire("steady"), "request " + i);
            clock.advance(100);
        }
    }
}
