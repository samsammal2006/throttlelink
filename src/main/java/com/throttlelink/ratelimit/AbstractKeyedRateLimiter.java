package com.throttlelink.ratelimit;

import java.time.Clock;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Shared plumbing for the keyed algorithms.
 *
 * <p>Concurrency model: a {@link ConcurrentHashMap} maps each key to a small mutable state object.
 * Different keys never contend. Updates to the same key are serialised by synchronising on that key's
 * state object (the critical section is a handful of arithmetic operations).
 *
 * <p>Idle cleanup: a state is evicted under its own lock after being idle for two windows. Eviction marks the
 * state as {@code evicted}; a thread that obtained the state just before eviction notices the flag and
 * retries with a fresh state, so a counter can never be updated after it has been removed from the map.
 * Because two windows of silence make every algorithm's state equal to a brand new state, eviction is invisible
 * to callers.
 *
 * <p>Memory safety: at most {@code maxKeys} keys are tracked. Beyond that, unknown keys share one overflow bucket,
 * so an attacker rotating keys cannot grow memory without bound (they can only exhaust the shared bucket).
 */
abstract class AbstractKeyedRateLimiter<S extends AbstractKeyedRateLimiter.KeyState> implements RateLimiter {

    static final String OVERFLOW_KEY = "\u0000overflow";
    private static final long MIN_SWEEP_INTERVAL_MS = 1_000L;

    /** Base class for per-key state. Fields are guarded by the state's own monitor. */
    static class KeyState {
        boolean evicted;
        long lastAccessMs;
    }

    protected final RateLimitRule rule;
    protected final int limit;
    protected final long windowMs;
    protected final Clock clock;

    private final int maxKeys;
    private final long idleAfterMs;
    private final long sweepIntervalMs;
    private final ConcurrentHashMap<String, S> states = new ConcurrentHashMap<>();
    private final AtomicLong lastSweepMs;

    protected AbstractKeyedRateLimiter(RateLimitRule rule, Clock clock, int maxKeys) {
        this.rule = Objects.requireNonNull(rule, "rule");
        this.clock = Objects.requireNonNull(clock, "clock");
        if (maxKeys < 1) {
            throw new IllegalArgumentException("maxKeys must be >= 1");
        }
        this.limit = rule.limit();
        this.windowMs = rule.windowMs();
        this.maxKeys = maxKeys;
        this.idleAfterMs = Math.multiplyExact(2L, windowMs);
        this.sweepIntervalMs = Math.max(MIN_SWEEP_INTERVAL_MS, windowMs);
        this.lastSweepMs = new AtomicLong(clock.millis());
    }

    /** Creates the initial state for a key first seen at {@code nowMs}. */
    protected abstract S newState(long nowMs);

    /** Makes the decision for one request. Called while holding {@code state}'s monitor. */
    protected abstract RateLimitResult decide(S state, long nowMs);

    @Override
    public final RateLimitResult acquire(String key) {
        Objects.requireNonNull(key, "key");
        long now = clock.millis();
        String effectiveKey = key;
        if (states.size() >= maxKeys && !states.containsKey(key)) {
            sweepIfStale(now);
            if (states.size() >= maxKeys && !states.containsKey(key)) {
                effectiveKey = OVERFLOW_KEY;
            }
        }

        RateLimitResult result;
        while (true) {
            S state = states.computeIfAbsent(effectiveKey, k -> newState(now));
            synchronized (state) {
                if (state.evicted) {
                    continue; // lost a race with the sweeper; retry with a fresh state
                }
                state.lastAccessMs = now;
                result = decide(state, now);
                break;
            }
        }
        sweepIfDue(now);
        return result;
    }

    @Override
    public RateLimitRule rule() {
        return rule;
    }

    @Override
    public int trackedKeys() {
        return states.size();
    }

    @Override
    public int evictIdleKeys() {
        long now = clock.millis();
        lastSweepMs.set(now);
        return sweep(now);
    }

    /** Opportunistic cleanup: at most one sweep per interval, performed by whichever caller wins the CAS. */
    private void sweepIfDue(long now) {
        long last = lastSweepMs.get();
        if (now - last >= sweepIntervalMs && lastSweepMs.compareAndSet(last, now)) {
            sweep(now);
        }
    }

    /** Used when the key table is full: sweep, but never more than once per second. */
    private void sweepIfStale(long now) {
        long last = lastSweepMs.get();
        if (now - last >= MIN_SWEEP_INTERVAL_MS && lastSweepMs.compareAndSet(last, now)) {
            sweep(now);
        }
    }

    private int sweep(long now) {
        int removed = 0;
        for (Map.Entry<String, S> entry : states.entrySet()) {
            S state = entry.getValue();
            synchronized (state) {
                if (!state.evicted && now - state.lastAccessMs >= idleAfterMs) {
                    state.evicted = true;
                    states.remove(entry.getKey(), state);
                    removed++;
                }
            }
        }
        return removed;
    }
}
