package com.throttlelink.ratelimit;

/** The rate limiting algorithms available behind the {@link RateLimiter} interface. */
public enum Algorithm {
    /** Counter per fixed time window. Cheapest, but allows up to 2x the limit around a window boundary. */
    FIXED_WINDOW,
    /** Keeps a timestamp for every allowed request. Exact, but O(limit) memory per key. */
    SLIDING_WINDOW_LOG,
    /** Weighted blend of the previous and current window counters. O(1) memory, close to exact. */
    SLIDING_WINDOW_COUNTER,
    /** Tokens refill continuously; allows bursts up to the bucket capacity, then a steady rate. */
    TOKEN_BUCKET
}
