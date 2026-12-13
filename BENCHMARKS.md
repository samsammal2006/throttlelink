# Benchmarks

> **No numbers are shipped with this repository.** Throughput depends entirely on your CPU, core count, JVM and
> OS, so every cell below is a placeholder until *you* run the benchmark. The table is overwritten by the script;
> nothing here was measured by the authors.

## What is measured

`src/test/java/com/throttlelink/bench/RateLimiterBenchmark.java` is a [JMH](https://github.com/openjdk/jmh)
benchmark of `RateLimiter.tryAcquire(key)` for all four algorithms with the rule *1000 requests per second per key*
and the real system clock:

| Scenario | Keys | What it mostly exercises |
|---|---:|---|
| One hot key | 1 | Lock contention on a single key. After the first 1000 calls in a second nearly every call is a **denial**, so this also measures the deny path. |
| Many keys | 262,144 | Hash map lookups and state touching for many different clients. Each key is far below its limit, so nearly every call is an **allow**. |

For each scenario there are two benchmark methods: `singleThread` (1 thread) and `multiThread`
(`Threads.MAX`, one thread per logical CPU). Throughput is reported in operations per second with JMH's 99.9%
confidence half-width.

This measures the limiter in isolation. It does **not** include HTTP, JSON, SQLite or the Caffeine cache; use the k6
scripts in `load-test/` for end-to-end numbers.

## How to run

```bash
scripts/run-benchmarks.sh           # full run: 3 warm-up + 5 measurement iterations of 2s, ~10 minutes
scripts/run-benchmarks.sh --quick   # smoke run: 1 warm-up + 2 measurement iterations, ~1 minute, rough numbers
```

The script compiles the project, builds the test classpath with Maven, runs `BenchmarkRunner` and rewrites the
section between the `BENCHMARK-RESULTS` markers below, including date, JVM, OS and CPU count. For a
trustworthy result: plug the machine in, close other applications, run the full (not `--quick`) mode, and repeat it a
couple of times to see the run-to-run variation.

Without the script (any OS with Maven):

```bash
mvn -q -DskipTests test-compile dependency:build-classpath -Dmdep.outputFile=target/benchmark.classpath -Dmdep.includeScope=test
java -cp "target/test-classes:target/classes:$(cat target/benchmark.classpath)" com.throttlelink.bench.BenchmarkRunner
# on Windows cmd/PowerShell use ';' instead of ':' in the -cp value
```

## Results

<!-- BENCHMARK-RESULTS:START -->
_Measured on 2026-12-13 &middot; OpenJDK 64-Bit Server VM 17.0.21.1 &middot; Windows 11 amd64 &middot; 8 logical CPUs &middot; QUICK smoke run (1 warm-up, 2 measurement iterations): numbers are rough. Error is the 99.9% confidence half-width reported by JMH._

**One hot key** (all threads share one key; mostly denials after the first 1000 requests per second)

| Algorithm | Single thread (ops/s) | Multi-thread (ops/s) | Threads used |
|---|---:|---:|---:|
| FIXED_WINDOW | 48,376,477 ± NaN | 17,864,232 ± NaN | 8 |
| SLIDING_WINDOW_LOG | 43,308,560 ± NaN | 16,465,744 ± NaN | 8 |
| SLIDING_WINDOW_COUNTER | 38,529,044 ± NaN | 14,884,427 ± NaN | 8 |
| TOKEN_BUCKET | 41,888,832 ± NaN | 14,099,466 ± NaN | 8 |

**262,144 distinct keys** (each key far below its limit; mostly allows)

| Algorithm | Single thread (ops/s) | Multi-thread (ops/s) | Threads used |
|---|---:|---:|---:|
| FIXED_WINDOW | 16,526,459 ± NaN | 36,328,943 ± NaN | 8 |
| SLIDING_WINDOW_LOG | 6,488,697 ± NaN | 9,918,061 ± NaN | 8 |
| SLIDING_WINDOW_COUNTER | 15,417,350 ± NaN | 36,100,835 ± NaN | 8 |
| TOKEN_BUCKET | 12,940,409 ± NaN | 37,202,838 ± NaN | 8 |
<!-- BENCHMARK-RESULTS:END -->

## HTTP load tests (k6)

End-to-end latency and error rate are measured with [k6](https://k6.io/) (free, open source). Record your own
results here after running them; see the README for installation and commands.

| Script | Profile | VUs (peak) | p95 latency | p99 latency | Error rate | Requests/s |
|---|---|---:|---:|---:|---:|---:|
| `load-test/redirect.js` | `loadtest` | `<YOUR VALUE>` | `<YOUR VALUE>` | `<YOUR VALUE>` | `<YOUR VALUE>` | `<YOUR VALUE>` |
| `load-test/shorten.js` | `loadtest` | `<YOUR VALUE>` | `<YOUR VALUE>` | `<YOUR VALUE>` | `<YOUR VALUE>` | `<YOUR VALUE>` |

Machine, JVM and k6 version: `<YOUR HARDWARE / VERSIONS>`
