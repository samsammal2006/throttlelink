package com.throttlelink.ratelimit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Clock;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import com.throttlelink.support.MutableClock;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class RateLimiterConcurrencyTest {

    private static final int THREADS = 100;

    /** Runs {@code task} on THREADS threads that all start at the same instant. */
    private static void runConcurrently(java.util.function.IntConsumer task) throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(THREADS);
        try {
            CountDownLatch ready = new CountDownLatch(THREADS);
            CountDownLatch go = new CountDownLatch(1);
            List<Future<?>> futures = new ArrayList<>();
            for (int t = 0; t < THREADS; t++) {
                final int threadIndex = t;
                futures.add(pool.submit(() -> {
                    ready.countDown();
                    try {
                        go.await();
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                        return;
                    }
                    task.accept(threadIndex);
                }));
            }
            assertTrue(ready.await(10, TimeUnit.SECONDS), "threads did not start");
            go.countDown();
            for (Future<?> f : futures) {
                f.get(60, TimeUnit.SECONDS); // propagates any exception thrown inside a task
            }
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    @DisplayName("100 threads on one key: exactly `limit` requests are allowed (frozen clock)")
    void hundredThreadsOneKeyFrozenClock() throws Exception {
        final int limit = 500;
        final int attemptsPerThread = 20; // 2000 attempts in total, 4x the limit
        for (Algorithm algorithm : Algorithm.values()) {
            RateLimiter limiter = RateLimiters.create(algorithm, new RateLimitRule(limit, 1000),
                    new MutableClock(MutableClock.DEFAULT_START));
            AtomicInteger allowed = new AtomicInteger();
            runConcurrently(t -> {
                for (int i = 0; i < attemptsPerThread; i++) {
                    if (limiter.tryAcquire("shared")) {
                        allowed.incrementAndGet();
                    }
                }
            });
            assertEquals(limit, allowed.get(), algorithm + ": allowed count must equal the limit exactly");
        }
    }

    @Test
    @DisplayName("100 threads on one key with the real clock: never more than the limit")
    void hundredThreadsOneKeyRealClock() throws Exception {
        final int limit = 300;
        for (Algorithm algorithm : Algorithm.values()) {
            // A 10 hour window will not roll over while the test runs (milliseconds). The only way to see more than
            // `limit` is a fixed window whose aligned boundary falls inside that interval: negligible probability.
            RateLimiter limiter = RateLimiters.create(algorithm,
                    new RateLimitRule(limit, 10L * 3_600_000L), Clock.systemUTC());
            AtomicInteger allowed = new AtomicInteger();
            runConcurrently(t -> {
                for (int i = 0; i < 50; i++) {
                    if (limiter.tryAcquire("shared")) {
                        allowed.incrementAndGet();
                    }
                }
            });
            assertTrue(allowed.get() <= limit, algorithm + ": allowed " + allowed.get() + " > limit " + limit);
            assertTrue(allowed.get() >= limit - 1, algorithm + ": suspiciously few allowed: " + allowed.get());
        }
    }

    @Test
    @DisplayName("100 threads over many keys: every key gets exactly its own limit")
    void hundredThreadsManyKeys() throws Exception {
        final int keys = 20;
        final int limit = 5;
        for (Algorithm algorithm : Algorithm.values()) {
            RateLimiter limiter = RateLimiters.create(algorithm, new RateLimitRule(limit, 1000),
                    new MutableClock(MutableClock.DEFAULT_START));
            ConcurrentHashMap<String, AtomicInteger> allowedPerKey = new ConcurrentHashMap<>();
            runConcurrently(t -> {
                for (int round = 0; round < 3; round++) {
                    for (int k = 0; k < keys; k++) {
                        String key = "key-" + k;
                        if (limiter.tryAcquire(key)) {
                            allowedPerKey.computeIfAbsent(key, x -> new AtomicInteger()).incrementAndGet();
                        }
                    }
                }
            });
            assertEquals(keys, allowedPerKey.size(), algorithm.name());
            allowedPerKey.forEach((key, count) ->
                    assertEquals(limit, count.get(), algorithm + " " + key));
            assertEquals(keys, limiter.trackedKeys(), algorithm.name());
        }
    }

    @Test
    @DisplayName("concurrent eviction never loses or double counts requests")
    void evictionRaceIsSafe() throws Exception {
        final int limit = 50;
        for (Algorithm algorithm : Algorithm.values()) {
            MutableClock clock = new MutableClock(MutableClock.DEFAULT_START);
            RateLimiter limiter = RateLimiters.create(algorithm, new RateLimitRule(limit, 1000), clock);
            AtomicInteger allowed = new AtomicInteger();
            // Thread 0 keeps sweeping while the others hammer the key. The clock never moves, so no key is ever
            // idle: the sweeper must not evict (and thereby reset) an active key.
            runConcurrently(t -> {
                if (t == 0) {
                    for (int i = 0; i < 2000; i++) {
                        limiter.evictIdleKeys();
                    }
                } else {
                    for (int i = 0; i < 20; i++) {
                        if (limiter.tryAcquire("shared")) {
                            allowed.incrementAndGet();
                        }
                    }
                }
            });
            assertEquals(limit, allowed.get(), algorithm.name());
        }
    }
}
