package com.throttlelink.ratelimit;

/**
 * Outcome of a single {@link RateLimiter#acquire(String)} call.
 *
 * @param allowed       whether the request may proceed
 * @param limit         the configured limit (requests per window, or bucket capacity)
 * @param remaining     requests that can still be made right now (0 when denied)
 * @param retryAfterMs  0 when allowed; otherwise how long to wait until a retry can succeed
 * @param resetAfterMs  how long until the key's budget is fully restored
 */
public record RateLimitResult(boolean allowed, int limit, int remaining, long retryAfterMs, long resetAfterMs) {

    public static RateLimitResult permit(int limit, int remaining, long resetAfterMs) {
        return new RateLimitResult(true, limit, Math.max(0, Math.min(limit, remaining)), 0L, Math.max(0L, resetAfterMs));
    }

    public static RateLimitResult deny(int limit, long retryAfterMs, long resetAfterMs) {
        return new RateLimitResult(false, limit, 0, Math.max(1L, retryAfterMs), Math.max(0L, resetAfterMs));
    }
}
