package com.throttlelink.ratelimit;

import java.time.Clock;

/**
 * Sliding window log: remembers the timestamp of every <em>allowed</em> request in the last {@code windowMs}.
 * A request is allowed if fewer than {@code limit} timestamps remain after dropping those older than the window.
 *
 * <p>Exact (no boundary burst) but memory is O(limit) per active key. The timestamp buffer is a primitive
 * ring buffer that grows on demand up to {@code limit}, so idle or low-traffic keys stay small.
 */
public final class SlidingWindowLogRateLimiter extends AbstractKeyedRateLimiter<SlidingWindowLogRateLimiter.State> {

    /** Minimal growable primitive ring buffer of timestamps. */
    static final class LongRing {
        private long[] buf = new long[8];
        private int head;
        private int size;

        int size() {
            return size;
        }

        long peekFirst() {
            return buf[head];
        }

        long peekLast() {
            return buf[(head + size - 1) % buf.length];
        }

        void pollFirst() {
            head = (head + 1) % buf.length;
            size--;
        }

        void addLast(long value, int maxSize) {
            if (size == buf.length) {
                int newLen = (int) Math.max(size + 1L, Math.min(2L * buf.length, maxSize));
                long[] bigger = new long[newLen];
                for (int i = 0; i < size; i++) {
                    bigger[i] = buf[(head + i) % buf.length];
                }
                buf = bigger;
                head = 0;
            }
            buf[(head + size) % buf.length] = value;
            size++;
        }
    }

    static final class State extends KeyState {
        final LongRing log = new LongRing();
    }

    public SlidingWindowLogRateLimiter(RateLimitRule rule, Clock clock) {
        this(rule, clock, RateLimiters.DEFAULT_MAX_KEYS);
    }

    public SlidingWindowLogRateLimiter(RateLimitRule rule, Clock clock, int maxKeys) {
        super(rule, clock, maxKeys);
    }

    @Override
    protected State newState(long nowMs) {
        State s = new State();
        s.lastAccessMs = nowMs;
        return s;
    }

    @Override
    protected RateLimitResult decide(State s, long now) {
        LongRing log = s.log;
        long cutoff = now - windowMs;
        while (log.size() > 0 && log.peekFirst() <= cutoff) {
            log.pollFirst();
        }
        if (log.size() < limit) {
            log.addLast(now, limit);
            // The newest entry is "now", so the log is fully empty again after one window.
            return RateLimitResult.permit(limit, limit - log.size(), windowMs);
        }
        long retry = Math.min(windowMs, log.peekFirst() + windowMs - now);
        long resetIn = Math.min(windowMs, log.peekLast() + windowMs - now);
        return RateLimitResult.deny(limit, retry, resetIn);
    }
}
