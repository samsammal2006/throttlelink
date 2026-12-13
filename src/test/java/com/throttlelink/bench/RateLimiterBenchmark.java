package com.throttlelink.bench;

import java.time.Clock;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;

import com.throttlelink.ratelimit.Algorithm;
import com.throttlelink.ratelimit.RateLimitRule;
import com.throttlelink.ratelimit.RateLimiter;
import com.throttlelink.ratelimit.RateLimiters;
import org.openjdk.jmh.annotations.Benchmark;
import org.openjdk.jmh.annotations.BenchmarkMode;
import org.openjdk.jmh.annotations.Level;
import org.openjdk.jmh.annotations.Mode;
import org.openjdk.jmh.annotations.OutputTimeUnit;
import org.openjdk.jmh.annotations.Param;
import org.openjdk.jmh.annotations.Scope;
import org.openjdk.jmh.annotations.Setup;
import org.openjdk.jmh.annotations.State;
import org.openjdk.jmh.annotations.Threads;

/**
 * Throughput of {@code tryAcquire} for the four algorithms.
 *
 * <p>Rule under test: 1000 requests per second per key, real system clock.
 * <ul>
 *   <li>{@code keys=1}: every thread fights over a single key. After the first 1000 requests of each second almost
 *       every call is a <em>denial</em>, so this mostly measures lock contention on one hot key and the cost of the
 *       deny path.</li>
 *   <li>{@code keys=262144}: calls spread over many keys, each far below its limit, so almost every call is an
 *       <em>allow</em> that touches a different key. This is the "many clients" case.</li>
 * </ul>
 * Run with {@code scripts/run-benchmarks.sh}; see BENCHMARKS.md.
 */
@State(Scope.Benchmark)
@BenchmarkMode(Mode.Throughput)
@OutputTimeUnit(TimeUnit.SECONDS)
public class RateLimiterBenchmark {

    @Param({"FIXED_WINDOW", "SLIDING_WINDOW_LOG", "SLIDING_WINDOW_COUNTER", "TOKEN_BUCKET"})
    public String algorithm;

    /** Must be 1 or a power of two (an index mask is used). */
    @Param({"1", "262144"})
    public int keys;

    private RateLimiter limiter;
    private String[] keyNames;
    private int mask;

    @Setup(Level.Trial)
    public void setup() {
        limiter = RateLimiters.create(Algorithm.valueOf(algorithm), new RateLimitRule(1000, 1000),
                Clock.systemUTC(), 1_000_000);
        keyNames = new String[keys];
        for (int i = 0; i < keys; i++) {
            keyNames[i] = "client-" + i;
        }
        mask = keys - 1;
    }

    /** Per-thread cursor so threads walk the key space independently without sharing a counter. */
    @State(Scope.Thread)
    public static class Cursor {
        private int index;

        @Setup(Level.Trial)
        public void init() {
            index = ThreadLocalRandom.current().nextInt();
        }

        int next(int mask) {
            return (index++) & mask;
        }
    }

    @Benchmark
    @Threads(1)
    public boolean singleThread(Cursor cursor) {
        return limiter.tryAcquire(keyNames[cursor.next(mask)]);
    }

    @Benchmark
    @Threads(Threads.MAX)
    public boolean multiThread(Cursor cursor) {
        return limiter.tryAcquire(keyNames[cursor.next(mask)]);
    }
}
