package com.throttlelink.web;

import java.io.IOException;
import java.nio.charset.StandardCharsets;

import com.throttlelink.config.ThrottleLinkProperties;
import com.throttlelink.ratelimit.RateLimitResult;
import com.throttlelink.ratelimit.RateLimiterRegistry;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Applies the rate limiter to every non-exempt request, before any controller runs.
 *
 * <p>Client identity: a request carrying a <em>configured</em> API key (header {@code X-API-Key} by default) is
 * limited per key with that key's multiplier; every other request is limited per client IP. Unknown keys are ignored
 * on purpose - otherwise a client could dodge limits by inventing a fresh key for every request.
 *
 * <p>Always sets {@code X-RateLimit-Limit}, {@code X-RateLimit-Remaining} and {@code X-RateLimit-Reset} (seconds).
 * Denied requests get status 429 plus {@code Retry-After} (seconds, rounded up).
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE + 10)
public class RateLimitFilter extends OncePerRequestFilter {

    private final RateLimiterRegistry registry;
    private final ThrottleLinkProperties.RateLimit config;

    public RateLimitFilter(RateLimiterRegistry registry, ThrottleLinkProperties properties) {
        this.registry = registry;
        this.config = properties.getRateLimit();
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        String route = config.isEnabled() ? Routes.classify(request.getMethod(), request.getRequestURI()) : null;
        if (route == null) {
            chain.doFilter(request, response);
            return;
        }

        String clientKey;
        double multiplier = 1.0;
        Double apiKeyMultiplier = lookupApiKey(request);
        if (apiKeyMultiplier != null) {
            clientKey = "key:" + request.getHeader(config.getClientHeader()).strip();
            multiplier = apiKeyMultiplier;
        } else {
            clientKey = "ip:" + clientIp(request);
        }

        RateLimitResult result = registry.acquire(route, clientKey, multiplier);
        response.setHeader("X-RateLimit-Limit", Integer.toString(result.limit()));
        response.setHeader("X-RateLimit-Remaining", Integer.toString(result.remaining()));
        response.setHeader("X-RateLimit-Reset", Long.toString(ceilSeconds(result.resetAfterMs())));

        if (result.allowed()) {
            chain.doFilter(request, response);
            return;
        }

        long retryAfterSeconds = Math.max(1L, ceilSeconds(result.retryAfterMs()));
        response.setStatus(429);
        response.setHeader("Retry-After", Long.toString(retryAfterSeconds));
        response.setContentType("application/json");
        response.setCharacterEncoding(StandardCharsets.UTF_8.name());
        response.getWriter().write("{\"error\":\"rate_limited\",\"message\":\"Too many requests. Retry in "
                + retryAfterSeconds + " second(s).\",\"retryAfterSeconds\":" + retryAfterSeconds + "}");
    }

    private Double lookupApiKey(HttpServletRequest request) {
        String header = config.getClientHeader();
        if (header == null || header.isBlank() || config.getApiKeys().isEmpty()) {
            return null;
        }
        String value = request.getHeader(header);
        if (value == null) {
            return null;
        }
        return config.getApiKeys().get(value.strip());
    }

    private String clientIp(HttpServletRequest request) {
        return ClientIp.resolve(request.getRemoteAddr(), request.getHeader("X-Forwarded-For"),
                config.isTrustForwardedFor(), config.getForwardedForHops());
    }

    private static long ceilSeconds(long millis) {
        return (millis + 999) / 1000;
    }
}
