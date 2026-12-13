package com.throttlelink.ratelimit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Map;

import com.throttlelink.support.MutableClock;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class RateLimiterRegistryTest {

    private static RateLimiterRegistry registry(Algorithm algorithm, MutableClock clock) {
        return new RateLimiterRegistry(algorithm,
                new RateLimitRule(5, 1000),
                Map.of("shorten", new RateLimitRule(2, 1000), "redirect", new RateLimitRule(10, 1000)),
                clock, 1000);
    }

    @Test
    @DisplayName("each route enforces its own rule; unknown routes use the default rule")
    void perRouteRules() {
        for (Algorithm algorithm : Algorithm.values()) {
            RateLimiterRegistry r = registry(algorithm, new MutableClock());
            assertTrue(r.acquire("shorten", "ip:1").allowed(), algorithm.name());
            assertTrue(r.acquire("shorten", "ip:1").allowed(), algorithm.name());
            assertFalse(r.acquire("shorten", "ip:1").allowed(), algorithm + ": shorten limit is 2");

            int allowed = 0;
            for (int i = 0; i < 20; i++) {
                if (r.acquire("other", "ip:1").allowed()) {
                    allowed++;
                }
            }
            assertEquals(5, allowed, algorithm + ": default limit is 5");
        }
    }

    @Test
    @DisplayName("the same client has an independent budget on every route")
    void routesAreIndependent() {
        RateLimiterRegistry r = registry(Algorithm.TOKEN_BUCKET, new MutableClock());
        r.acquire("shorten", "ip:1");
        r.acquire("shorten", "ip:1");
        assertFalse(r.acquire("shorten", "ip:1").allowed());
        assertTrue(r.acquire("redirect", "ip:1").allowed());
    }

    @Test
    @DisplayName("a multiplier scales the route limit for privileged clients without affecting others")
    void multiplier() {
        RateLimiterRegistry r = registry(Algorithm.SLIDING_WINDOW_LOG, new MutableClock());
        for (int i = 0; i < 6; i++) {
            assertTrue(r.acquire("shorten", "key:premium", 3.0).allowed(), "premium request " + i);
        }
        assertFalse(r.acquire("shorten", "key:premium", 3.0).allowed(), "2 * 3 = 6 requests allowed");

        assertTrue(r.acquire("shorten", "ip:9").allowed());
        assertTrue(r.acquire("shorten", "ip:9").allowed());
        assertFalse(r.acquire("shorten", "ip:9").allowed(), "normal clients keep the base limit");
    }

    @Test
    @DisplayName("the rule of a route is exposed")
    void ruleFor() {
        RateLimiterRegistry r = registry(Algorithm.FIXED_WINDOW, new MutableClock());
        assertEquals(new RateLimitRule(2, 1000), r.ruleFor("shorten"));
        assertEquals(new RateLimitRule(5, 1000), r.ruleFor("anything-else"));
        assertEquals(Algorithm.FIXED_WINDOW, r.algorithm());
    }

    @Test
    @DisplayName("idle keys are swept across all limiters")
    void sweepsAllLimiters() {
        MutableClock clock = new MutableClock();
        RateLimiterRegistry r = registry(Algorithm.FIXED_WINDOW, clock);
        r.acquire("shorten", "a");
        r.acquire("redirect", "b");
        r.acquire("shorten", "c", 2.0);
        assertEquals(3, r.trackedKeys());
        clock.advance(2000);
        assertEquals(3, r.evictIdleKeys());
        assertEquals(0, r.trackedKeys());
    }

    @Test
    @DisplayName("invalid multipliers are rejected")
    void invalidMultiplier() {
        RateLimiterRegistry r = registry(Algorithm.FIXED_WINDOW, new MutableClock());
        assertThrows(IllegalArgumentException.class, () -> r.acquire("shorten", "a", 0));
        assertThrows(IllegalArgumentException.class, () -> r.acquire("shorten", "a", -1));
        assertThrows(IllegalArgumentException.class, () -> r.acquire("shorten", "a", Double.NaN));
        assertThrows(IllegalArgumentException.class, () -> r.acquire("shorten", "a", Double.POSITIVE_INFINITY));
    }
}
