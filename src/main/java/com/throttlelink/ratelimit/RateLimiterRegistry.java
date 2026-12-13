package com.throttlelink.ratelimit;

import java.time.Clock;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Holds one {@link RateLimiter} per (route, limit tier) and hands out decisions per client key.
 *
 * <ul>
 *   <li><b>Per route</b>: every route name has its own {@link RateLimitRule}; unknown routes use the default rule.</li>
 *   <li><b>Per client</b>: callers pass a client key (IP, API key, ...). A {@code multiplier} scales the route's limit
 *       for privileged clients (e.g. 10.0 for a premium API key). Limiters are created lazily per distinct scaled limit,
 *       so the number of limiters is bounded by the number of configured tiers, never by client input.</li>
 * </ul>
 */
public final class RateLimiterRegistry {

    private final Algorithm algorithm;
    private final RateLimitRule defaultRule;
    private final Map<String, RateLimitRule> routeRules;
    private final Clock clock;
    private final int maxKeys;
    private final ConcurrentHashMap<String, RateLimiter> limiters = new ConcurrentHashMap<>();

    public RateLimiterRegistry(Algorithm algorithm, RateLimitRule defaultRule, Map<String, RateLimitRule> routeRules,
                               Clock clock, int maxKeys) {
        this.algorithm = Objects.requireNonNull(algorithm, "algorithm");
        this.defaultRule = Objects.requireNonNull(defaultRule, "defaultRule");
        this.routeRules = Map.copyOf(Objects.requireNonNull(routeRules, "routeRules"));
        this.clock = Objects.requireNonNull(clock, "clock");
        this.maxKeys = maxKeys;
    }

    public Algorithm algorithm() {
        return algorithm;
    }

    /** The configured (unscaled) rule for a route. */
    public RateLimitRule ruleFor(String route) {
        return routeRules.getOrDefault(route, defaultRule);
    }

    public RateLimitResult acquire(String route, String clientKey) {
        return acquire(route, clientKey, 1.0);
    }

    public RateLimitResult acquire(String route, String clientKey, double multiplier) {
        if (!(multiplier > 0) || Double.isInfinite(multiplier)) {
            throw new IllegalArgumentException("multiplier must be a positive finite number");
        }
        RateLimitRule base = ruleFor(route);
        int scaledLimit = (int) Math.max(1L, Math.min(Integer.MAX_VALUE, Math.round(base.limit() * multiplier)));
        String limiterKey = route + "@" + scaledLimit;
        RateLimiter limiter = limiters.computeIfAbsent(limiterKey,
                k -> RateLimiters.create(algorithm, new RateLimitRule(scaledLimit, base.windowMs()), clock, maxKeys));
        return limiter.acquire(clientKey);
    }

    /** Sweeps idle keys in every limiter. Safe to call from a scheduler. */
    public int evictIdleKeys() {
        int removed = 0;
        for (RateLimiter limiter : limiters.values()) {
            removed += limiter.evictIdleKeys();
        }
        return removed;
    }

    public int trackedKeys() {
        int total = 0;
        for (RateLimiter limiter : limiters.values()) {
            total += limiter.trackedKeys();
        }
        return total;
    }
}
