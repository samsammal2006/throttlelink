package com.throttlelink.web;

import com.throttlelink.ratelimit.RateLimiterRegistry;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Periodically evicts rate limiter state of clients that went quiet. The limiters also sweep opportunistically
 * while traffic flows; this covers the case where traffic stops entirely.
 */
@Component
public class IdleKeySweeper {

    private final RateLimiterRegistry registry;

    public IdleKeySweeper(RateLimiterRegistry registry) {
        this.registry = registry;
    }

    @Scheduled(fixedDelayString = "${throttlelink.rate-limit.cleanup-interval-ms:60000}")
    public void sweep() {
        registry.evictIdleKeys();
    }
}
