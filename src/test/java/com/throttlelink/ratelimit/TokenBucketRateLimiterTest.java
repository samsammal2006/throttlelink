package com.throttlelink.ratelimit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.throttlelink.support.MutableClock;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** Rule used throughout: capacity 10, refill 10 tokens per 1000ms, i.e. one token every 100ms. */
class TokenBucketRateLimiterTest {

    private static final long T0 = MutableClock.DEFAULT_START;

    private static TokenBucketRateLimiter limiter(MutableClock clock) {
        return new TokenBucketRateLimiter(new RateLimitRule(10, 1000), clock);
    }

    private static void drain(RateLimiter l, String key) {
        for (int i = 0; i < 10; i++) {
            assertTrue(l.tryAcquire(key), "draining token " + i);
        }
    }

    @Test
    @DisplayName("boundary: a full bucket allows a burst of `capacity` requests, then denies")
    void burstThenDeny() {
        MutableClock clock = new MutableClock(T0);
        TokenBucketRateLimiter l = limiter(clock);
        drain(l, "k");
        RateLimitResult denied = l.acquire("k");
        assertFalse(denied.allowed());
        assertEquals(100, denied.retryAfterMs(), "one token takes 100ms to refill");
    }

    @Test
    @DisplayName("refill rate: one request is admitted every 100ms once the burst is spent")
    void steadyRefill() {
        MutableClock clock = new MutableClock(T0);
        TokenBucketRateLimiter l = limiter(clock);
        drain(l, "k");
        for (int i = 0; i < 20; i++) {
            clock.advance(100);
            assertTrue(l.tryAcquire("k"), "refilled token " + i);
            assertFalse(l.tryAcquire("k"), "no second token yet, round " + i);
        }
    }

    @Test
    @DisplayName("refill is continuous, not stepwise: fractional tokens accumulate")
    void partialRefill() {
        MutableClock clock = new MutableClock(T0);
        TokenBucketRateLimiter l = limiter(clock);
        drain(l, "k");
        clock.advance(250); // 2.5 tokens
        RateLimitResult first = l.acquire("k");
        assertTrue(first.allowed());
        assertEquals(1, first.remaining());
        RateLimitResult second = l.acquire("k");
        assertTrue(second.allowed());
        assertEquals(0, second.remaining());
        RateLimitResult third = l.acquire("k");
        assertFalse(third.allowed());
        assertEquals(50, third.retryAfterMs(), "0.5 tokens left, 50ms to the next whole token");
    }

    @Test
    @DisplayName("the bucket never holds more than its capacity, however long the idle period")
    void capacityIsCapped() {
        MutableClock clock = new MutableClock(T0);
        TokenBucketRateLimiter l = limiter(clock);
        drain(l, "k");
        clock.advance(10_000);
        drain(l, "k");
        assertFalse(l.tryAcquire("k"));
    }

    @Test
    @DisplayName("burst versus steady: both patterns are served when within the average rate")
    void burstVersusSteady() {
        MutableClock clock = new MutableClock(T0);
        TokenBucketRateLimiter l = limiter(clock);
        drain(l, "burst");
        assertFalse(l.tryAcquire("burst"));

        for (int i = 0; i < 100; i++) { // exactly the refill rate
            assertTrue(l.tryAcquire("steady"), "request " + i);
            clock.advance(100);
        }
    }

    @Test
    @DisplayName("a clock that steps backwards neither throws nor grants extra tokens")
    void clockGoingBackwards() {
        MutableClock clock = new MutableClock(T0);
        TokenBucketRateLimiter l = limiter(clock);
        drain(l, "k");
        clock.advance(-500);
        assertFalse(l.tryAcquire("k"));
        clock.advance(500); // back at T0: no credit for the round trip
        assertFalse(l.tryAcquire("k"));
        clock.advance(100);
        assertTrue(l.tryAcquire("k"));
    }

    @Test
    @DisplayName("remaining reports whole tokens left")
    void remaining() {
        MutableClock clock = new MutableClock(T0);
        TokenBucketRateLimiter l = limiter(clock);
        assertEquals(9, l.acquire("k").remaining());
        assertEquals(8, l.acquire("k").remaining());
    }
}
