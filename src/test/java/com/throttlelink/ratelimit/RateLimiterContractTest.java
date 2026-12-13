package com.throttlelink.ratelimit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.throttlelink.support.MutableClock;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** Behaviour every algorithm must share, run against all four implementations with a fake clock. */
class RateLimiterContractTest {

    private static final long T0 = MutableClock.DEFAULT_START;

    private static RateLimiter limiter(Algorithm algorithm, int limit, long windowMs, MutableClock clock) {
        return RateLimiters.create(algorithm, new RateLimitRule(limit, windowMs), clock);
    }

    @Test
    @DisplayName("never allows more than the limit while time stands still")
    void neverAllowsMoreThanLimit() {
        for (Algorithm algorithm : Algorithm.values()) {
            RateLimiter l = limiter(algorithm, 10, 1000, new MutableClock(T0));
            int allowed = 0;
            for (int i = 0; i < 100; i++) {
                if (l.tryAcquire("client")) {
                    allowed++;
                }
            }
            assertEquals(10, allowed, algorithm.name());
        }
    }

    @Test
    @DisplayName("result fields are consistent for allowed and denied requests")
    void resultFieldsAreConsistent() {
        for (Algorithm algorithm : Algorithm.values()) {
            RateLimiter l = limiter(algorithm, 3, 1000, new MutableClock(T0));
            for (int expectedRemaining = 2; expectedRemaining >= 0; expectedRemaining--) {
                RateLimitResult r = l.acquire("k");
                assertTrue(r.allowed(), algorithm + " should allow");
                assertEquals(expectedRemaining, r.remaining(), algorithm + " remaining");
                assertEquals(0L, r.retryAfterMs(), algorithm + " retryAfter when allowed");
                assertEquals(3, r.limit(), algorithm + " limit");
            }
            RateLimitResult denied = l.acquire("k");
            assertFalse(denied.allowed(), algorithm + " should deny");
            assertEquals(0, denied.remaining(), algorithm + " remaining when denied");
            assertTrue(denied.retryAfterMs() >= 1, algorithm + " retryAfter must be positive");
            assertTrue(denied.resetAfterMs() >= denied.retryAfterMs(), algorithm + " reset >= retryAfter");
        }
    }

    @Test
    @DisplayName("waiting retryAfterMs is enough to be admitted, and one millisecond less is not")
    void retryAfterIsHonest() {
        for (Algorithm algorithm : Algorithm.values()) {
            MutableClock clock = new MutableClock(T0 + 250);
            RateLimiter l = limiter(algorithm, 5, 1000, clock);
            for (int i = 0; i < 5; i++) {
                assertTrue(l.tryAcquire("k"), algorithm.name());
            }
            RateLimitResult denied = l.acquire("k");
            assertFalse(denied.allowed(), algorithm.name());

            clock.advance(denied.retryAfterMs() - 1);
            assertFalse(l.tryAcquire("k"), algorithm + ": must still be denied 1ms early");
            clock.advance(1);
            assertTrue(l.tryAcquire("k"), algorithm + ": must be admitted after retryAfterMs");
        }
    }

    @Test
    @DisplayName("full limit is available again after two idle windows")
    void recoversAfterIdle() {
        for (Algorithm algorithm : Algorithm.values()) {
            MutableClock clock = new MutableClock(T0);
            RateLimiter l = limiter(algorithm, 4, 1000, clock);
            for (int i = 0; i < 10; i++) {
                l.tryAcquire("k");
            }
            clock.advance(2000);
            int allowed = 0;
            for (int i = 0; i < 10; i++) {
                if (l.tryAcquire("k")) {
                    allowed++;
                }
            }
            assertEquals(4, allowed, algorithm.name());
        }
    }

    @Test
    @DisplayName("keys are limited independently")
    void keysAreIndependent() {
        for (Algorithm algorithm : Algorithm.values()) {
            RateLimiter l = limiter(algorithm, 1, 1000, new MutableClock(T0));
            assertTrue(l.tryAcquire("a"), algorithm.name());
            assertFalse(l.tryAcquire("a"), algorithm.name());
            assertTrue(l.tryAcquire("b"), algorithm + ": b must not be affected by a");
        }
    }

    @Test
    @DisplayName("idle keys are evicted after two windows, active ones are kept")
    void idleKeysAreEvicted() {
        for (Algorithm algorithm : Algorithm.values()) {
            MutableClock clock = new MutableClock(T0);
            RateLimiter l = limiter(algorithm, 2, 1000, clock);
            l.tryAcquire("a");
            l.tryAcquire("b");
            assertEquals(2, l.trackedKeys(), algorithm.name());

            clock.advance(1999);
            assertEquals(0, l.evictIdleKeys(), algorithm + ": not idle long enough yet");
            assertEquals(2, l.trackedKeys(), algorithm.name());

            l.tryAcquire("b"); // b stays active
            clock.advance(1);
            assertEquals(1, l.evictIdleKeys(), algorithm + ": only a is idle");
            assertEquals(1, l.trackedKeys(), algorithm.name());

            clock.advance(2000);
            assertEquals(1, l.evictIdleKeys(), algorithm + ": b is idle now");
            assertEquals(0, l.trackedKeys(), algorithm.name());
        }
    }

    @Test
    @DisplayName("eviction is invisible: an evicted key starts with a full budget")
    void evictionIsInvisible() {
        for (Algorithm algorithm : Algorithm.values()) {
            MutableClock clock = new MutableClock(T0);
            RateLimiter l = limiter(algorithm, 3, 1000, clock);
            for (int i = 0; i < 3; i++) {
                l.tryAcquire("a");
            }
            clock.advance(2000);
            l.evictIdleKeys();
            RateLimitResult r = l.acquire("a");
            assertTrue(r.allowed(), algorithm.name());
            assertEquals(2, r.remaining(), algorithm.name());
        }
    }

    @Test
    @DisplayName("cleanup also happens automatically while traffic flows")
    void automaticCleanupDuringTraffic() {
        for (Algorithm algorithm : Algorithm.values()) {
            MutableClock clock = new MutableClock(T0);
            RateLimiter l = limiter(algorithm, 5, 1000, clock);
            l.tryAcquire("old-1");
            l.tryAcquire("old-2");
            clock.advance(5000);
            l.tryAcquire("fresh"); // triggers the opportunistic sweep
            assertEquals(1, l.trackedKeys(), algorithm + ": old keys should have been swept");
        }
    }

    @Test
    @DisplayName("the number of tracked keys is capped; unknown keys beyond the cap share one bucket")
    void keyCapIsEnforced() {
        for (Algorithm algorithm : Algorithm.values()) {
            RateLimiter l = RateLimiters.create(algorithm, new RateLimitRule(1, 1000), new MutableClock(T0), 2);
            assertTrue(l.tryAcquire("a"), algorithm.name());
            assertTrue(l.tryAcquire("b"), algorithm.name());
            assertTrue(l.tryAcquire("c"), algorithm + ": first overflow client uses the shared bucket");
            assertFalse(l.tryAcquire("d"), algorithm + ": shared bucket is now exhausted");
            assertFalse(l.tryAcquire("c"), algorithm + ": still the shared bucket");
            assertEquals(3, l.trackedKeys(), algorithm + ": a, b and the overflow bucket");
            assertFalse(l.tryAcquire("a"), algorithm + ": known keys keep their own state");
        }
    }

    @Test
    @DisplayName("invalid input is rejected")
    void invalidInput() {
        assertThrows(IllegalArgumentException.class, () -> new RateLimitRule(0, 1000));
        assertThrows(IllegalArgumentException.class, () -> new RateLimitRule(1, 0));
        for (Algorithm algorithm : Algorithm.values()) {
            RateLimiter l = limiter(algorithm, 1, 1000, new MutableClock(T0));
            assertThrows(NullPointerException.class, () -> l.acquire(null), algorithm.name());
            assertThrows(IllegalArgumentException.class,
                    () -> RateLimiters.create(algorithm, new RateLimitRule(1, 1000), new MutableClock(T0), 0));
        }
    }

    @Test
    @DisplayName("limiter reports the rule it enforces")
    void exposesRule() {
        RateLimitRule rule = new RateLimitRule(7, 2500);
        for (Algorithm algorithm : Algorithm.values()) {
            assertEquals(rule, RateLimiters.create(algorithm, rule, new MutableClock(T0)).rule(), algorithm.name());
        }
    }
}
