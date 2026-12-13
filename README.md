# ThrottleLink

A URL shortener protected by a **pluggable rate limiter**. Java 17, Spring Boot 3, Maven, SQLite, Caffeine. No login,
no paid services, no API keys, no external database.

* Four rate limiting algorithms (fixed window, sliding window log, sliding window counter, token bucket) behind one
  `RateLimiter` interface, in a package with **no Spring dependency**. Switch with one line in `application.yml`.
* Per-route limits and per-client limits (client IP, or a configured API key with a multiplier).
* Shortener with Base62 codes, custom aliases, expiry (410), click statistics, SSRF-aware URL validation.
* Single-page front-end (plain HTML/CSS/JS, light and dark mode).
* JUnit 5 unit, concurrency and MockMvc integration tests; a JMH benchmark; k6 load tests.

[![CI](https://github.com/samsammal2006/throttlelink/actions/workflows/ci.yml/badge.svg)](https://github.com/samsammal2006/throttlelink/actions/workflows/ci.yml)
![Java 17](https://img.shields.io/badge/Java-17-blue)
![Spring Boot 3](https://img.shields.io/badge/Spring%20Boot-3-6db33f)
[![License: MIT](https://img.shields.io/badge/License-MIT-yellow.svg)](LICENSE)

**Project page:** https://samsammal2006.github.io/throttlelink/ (static overview with screenshots)

## Contents

[Quick start](#quick-start) · [Live demo and hosting](#live-demo-and-hosting) · [Architecture](#architecture) · [Algorithms](#rate-limiting-algorithms) ·
[API](#api) · [Configuration](#configuration) · [How to test](#how-to-test) · [Benchmarks](#benchmarks) ·
[k6 load tests](#load-testing-with-k6) · [Design decisions](#design-decisions) · [Limitations](#limitations) ·
[Going distributed with Redis](#going-distributed-with-redis)

## Quick start

Requirements: JDK 17+ and Maven 3.9+ (or just Docker).

```bash
mvn clean verify                       # build + all tests + coverage report
java -jar target/throttlelink-1.0.0.jar
# open http://localhost:8080
```

With Docker:

```bash
docker compose up --build              # http://localhost:8080, data kept in the throttlelink-data volume
```

Try it:

```bash
curl -s -X POST localhost:8080/api/shorten -H 'Content-Type: application/json' \
     -d '{"url":"https://example.com/some/long/path"}'
```

## Live demo and hosting

There are two different things you can publish, and it helps to keep them apart:

| | What it is | Cost | Notes |
|---|---|---|---|
| **Project page** (`docs/`) | A static page with screenshots and the overview, served by **GitHub Pages** | Free, always on | Cannot run the Java app: Pages only serves static files |
| **Live demo** (`render.yaml`, `Dockerfile`) | The real application running on a Docker host | Free tier available | See the limits below |

**Publish the project page:** repository **Settings → Pages → Build and deployment → Source: Deploy from a branch →
Branch `main`, folder `/docs` → Save.** The site appears at `https://<your-username>.github.io/throttlelink/` after a minute.

**Run the live demo on Render's free tier:** push the repo to GitHub, then on render.com choose **New → Blueprint**, select
the repository and apply. Render builds the `Dockerfile` using `render.yaml`. Then add the demo URL to the repository's
**About → Website** box. Known limits of that free tier (per
[Render's documentation](https://render.com/docs/free)):

* The service **sleeps after about 15 minutes without traffic** and takes about a minute to wake up.
* The **disk is ephemeral**: the SQLite file, and so **every link, is lost** whenever the service restarts, redeploys or
  sleeps. Fine for showing the app off, not for real use. Fixing it needs a paid plan with a persistent disk mounted at `/data`
  (or moving storage to an external database, see [Limitations](#limitations)).
* Render does not document how many proxies sit in front of a service. Because the rate limiter keys on the client IP,
  `render.yaml` therefore leaves `trust-forwarded-for` **off** (all visitors share one budget) and raises the demo limits.
  If you want per-visitor limits there, work out the correct `forwarded-for-hops` for your platform first; trusting the
  wrong number lets clients forge their address, see [Behind a proxy](#configuration).

Any host that can run a Docker image and keeps a volume at `/data` works with the same `Dockerfile`; the app reads the
`PORT` environment variable that most platforms set.

## Architecture

```mermaid
flowchart LR
    Client([Browser / curl / k6]) --> Filter

    subgraph App["Spring Boot application"]
        Filter["RateLimitFilter<br/>(servlet filter)"]
        Registry["RateLimiterRegistry<br/>one limiter per route + limit tier"]
        Core["ratelimit package (no Spring)<br/>FixedWindow | SlidingWindowLog |<br/>SlidingWindowCounter | TokenBucket"]
        Controller["LinkController<br/>shorten / redirect / stats"]
        Service["LinkService"]
        Cache[("Caffeine cache<br/>links + negative cache")]
        Clicks["ClickRecorder<br/>in-memory counters, batched flush"]
        Validator["UrlValidator<br/>SSRF-aware"]
        Repo["LinkRepository (JDBC)"]
        DB[("SQLite file<br/>WAL mode")]

        Filter -->|"allowed"| Controller
        Filter -. "429 + Retry-After" .-> Client
        Filter --> Registry --> Core
        Controller --> Service
        Service --> Validator
        Service --> Cache
        Cache -->|miss| Repo --> DB
        Service --> Clicks -->|"every 1s / before stats / on shutdown"| Repo
    end
```

**Request flow.** The filter classifies the request into a route (`shorten`, `redirect`, `stats`, `default`),
identifies the client (configured API key, else IP) and asks the registry for a decision. Denied requests are answered
immediately with `429`; allowed ones continue to the controller. Redirects are served from the Caffeine cache; the
click is only counted in memory and written to SQLite in batches, so the redirect path never waits for the database.

**Packages**

| Package | Responsibility |
|---|---|
| `com.throttlelink.ratelimit` | Framework-free limiter core: `RateLimiter`, four algorithms, `RateLimiterRegistry`, `RateLimiters` factory |
| `com.throttlelink.link` | Shortener domain: `LinkService`, `UrlValidator`, `Base62`, repository, click recorder |
| `com.throttlelink.web` | HTTP layer: controller, `RateLimitFilter`, exception mapping, route classification |
| `com.throttlelink.config` | Typed configuration and bean wiring |

## Rate limiting algorithms

Rule notation: *N requests per window W*.

| | Fixed window counter | Sliding window log | Sliding window counter | Token bucket |
|---|---|---|---|---|
| **How it works** | One counter per aligned window; resets at the boundary | Stores a timestamp for every allowed request in the last W | Counters for the current and previous window, weighted by overlap | Bucket of N tokens refilled continuously at N/W per second |
| **Accuracy** | Exact within a window, but **up to 2N** in a short span around a boundary | **Exact** | Approximation: assumes the previous window's traffic was evenly spread | Exact for its model (burst N, then N/W sustained) |
| **Memory per active key** | O(1): 2 numbers | **O(N)**: one `long` per request in the window | O(1): 3 numbers | O(1): 2 numbers |
| **Time per request** | O(1) | Amortised O(1), O(N) worst case when many entries expire at once | O(1) | O(1) |
| **Burst behaviour** | Allows N at the end and N at the start of the next window | Never more than N in any W-long interval | Smooths the boundary; very close to N per any W | Allows an immediate burst of N after idling, then N/W steadily; **burst size and rate are one knob** here |
| **`retryAfter` quality** | Exact (time to window end) | Exact (time until oldest entry expires) | Computed from the estimate; exact in tests, a hint under skewed history | Exact (time until one token has refilled) |
| **Best for** | Cheap quotas where boundary bursts do not matter | Small limits where exactness matters (login attempts) | General purpose API limiting at scale | APIs that should tolerate short bursts but bound the average rate |
| **Main trade-off** | Boundary burst | Memory grows with the limit and the number of keys | Approximate | Permits bursts by design |

The default is **sliding window counter**: constant memory and no boundary double-burst.

**Concurrency and cleanup.** Every limiter keeps a `ConcurrentHashMap<String, State>`; different keys never contend, and
requests for the same key serialise on that key's state object for a handful of arithmetic operations. Idle keys
(untouched for two windows, at which point their state is indistinguishable from a new key) are evicted by an
opportunistic sweep during traffic and by a scheduled sweeper. Eviction takes the key's lock and marks the state as
evicted so a racing request retries with a fresh state instead of updating a removed counter. Each limiter tracks at
most `max-keys` keys; further unknown keys share one overflow bucket, so rotating keys cannot exhaust memory.

**Clock.** All limiters take an injectable `java.time.Clock`; the tests use a hand-driven `MutableClock`.

## API

Base URL `http://localhost:8080`. Errors are JSON: `{"error": "...", "message": "..."}`.

### `POST /api/shorten`

| Field | Type | Notes |
|---|---|---|
| `url` | string, required | `http`/`https` only, ≤ 2048 chars, no credentials, no private or loopback target |
| `customAlias` | string, optional | 3-32 chars of `A-Z a-z 0-9 - _`; reserved: `api`, `index`, `favicon`, `robots`, `static`, `assets`, `health`, `admin` |
| `expiresInSeconds` | integer, optional | 1 to 315,360,000 (10 years); omit for a link that never expires |

```bash
curl -i -X POST localhost:8080/api/shorten -H 'Content-Type: application/json' \
     -d '{"url":"https://example.com/docs","customAlias":"docs","expiresInSeconds":86400}'
```
```json
{
  "code": "docs",
  "shortUrl": "http://localhost:8080/docs",
  "originalUrl": "https://example.com/docs",
  "createdAt": "2026-12-07T09:30:00.123Z",
  "expiresAt": "2026-12-08T09:30:00.123Z"
}
```
Status: `201` created · `400` invalid URL/alias/expiry/body · `409` alias taken · `429` rate limited.

### `GET /{code}`

```bash
curl -i localhost:8080/docs
# HTTP/1.1 302    Location: https://example.com/docs    Cache-Control: no-store
```
`302` with `Location` and one recorded click (HEAD requests are redirected but not counted) · `404` unknown ·
`410` expired · `429`.

### `GET /api/stats/{code}`

```bash
curl -s localhost:8080/api/stats/docs
```
```json
{
  "code": "docs",
  "url": "https://example.com/docs",
  "totalClicks": 5,
  "createdAt": "2026-12-07T09:30:00.123Z",
  "expiresAt": "2026-12-08T09:30:00.123Z",
  "expired": false,
  "clicksPerDay": [
    { "date": "2026-12-07", "clicks": 3 },
    { "date": "2026-12-08", "clicks": 2 }
  ]
}
```
Days are UTC; at most the most recent 366 days with clicks are returned. Stats remain available after a link expires.

### `GET /api/health`
`{"status":"UP"}` - exempt from rate limiting; used by the Docker health check.

### Rate limit headers and 429

Every rate-limited response carries:

| Header | Meaning |
|---|---|
| `X-RateLimit-Limit` | Limit of the rule that applied (after any API key multiplier) |
| `X-RateLimit-Remaining` | Requests still allowed right now |
| `X-RateLimit-Reset` | Seconds until the budget is fully restored |

```bash
for i in $(seq 1 12); do
  curl -s -o /dev/null -D - -X POST localhost:8080/api/shorten \
       -H 'Content-Type: application/json' -d '{"url":"https://example.com"}' | grep -iE 'HTTP/|x-ratelimit|retry-after'
done
```
The 11th request (default `shorten` limit is 10 per minute) answers:
```
HTTP/1.1 429
X-RateLimit-Limit: 10
X-RateLimit-Remaining: 0
X-RateLimit-Reset: 60
Retry-After: 6
{"error":"rate_limited","message":"Too many requests. Retry in 6 second(s).","retryAfterSeconds":6}
```
(`Retry-After` varies with the algorithm and timing.) The front-end static files and `/api/health` are not limited;
every other path, including unknown ones, is limited under the `default` route.

## Configuration

Everything lives in `src/main/resources/application.yml` and can be overridden by environment variables or command-line
flags (Spring relaxed binding), e.g. `THROTTLELINK_RATELIMIT_ALGORITHM=TOKEN_BUCKET` or
`--throttlelink.rate-limit.algorithm=TOKEN_BUCKET`.

```yaml
throttlelink:
  db-path: ./data/throttlelink.db      # env: THROTTLELINK_DBPATH
  base-url: ""                         # public origin for returned short URLs; empty = derive from the request
  code-length: 7
  rate-limit:
    enabled: true
    algorithm: SLIDING_WINDOW_COUNTER  # FIXED_WINDOW | SLIDING_WINDOW_LOG | SLIDING_WINDOW_COUNTER | TOKEN_BUCKET
    max-keys: 100000                   # tracked keys per limiter; more unknown keys share one overflow bucket
    client-header: X-API-Key
    trust-forwarded-for: false         # true only behind a reverse proxy you control
    forwarded-for-hops: 1              # trusted proxies that append to X-Forwarded-For
    default-rule: { limit: 120, window: 1m }
    routes:
      shorten:  { limit: 10,  window: 1m }   # POST /api/shorten
      redirect: { limit: 300, window: 1m }   # GET  /{code}
      stats:    { limit: 60,  window: 1m }   # GET  /api/stats/{code}
    api-keys: {}                       # e.g. { my-partner-key: 10 }  -> 10x every route limit
  validation:
    resolve-dns: false
```

**Per-client limits.** Clients are identified by IP (`request.getRemoteAddr()`). A request that carries a header
(`X-API-Key` by default) whose value is listed under `api-keys` is limited **by that key** with the configured
multiplier applied to every route limit. Unknown key values are ignored and the request is limited by IP, otherwise
anyone could dodge limits by sending a fresh made-up key each time. API keys are secrets: don't commit real ones;
supply them through an extra config file (`--spring.config.additional-location=file:/etc/throttlelink/keys.yml`) or
environment variables.

**Behind a proxy.** Behind a reverse proxy the TCP peer is the proxy, so without help every visitor shares one rate
limit. Set `trust-forwarded-for: true` only if the proxies in front of the app are ones you control, and set
`forwarded-for-hops` to the number of them that append to `X-Forwarded-For` (default 1). The client is the entry
that many positions from the **right**; entries further left are client-controlled and never used. If the header is
shorter than expected or malformed, the TCP peer address is used. Also set `base-url` (or
`SERVER_FORWARDHEADERSSTRATEGY=framework`) so returned short links use your public https origin.

## How to test

```bash
mvn clean verify
```

This compiles, runs all JUnit 5 tests through Surefire and writes a JaCoCo coverage report to
`target/site/jacoco/index.html`. Test reports are in `target/surefire-reports/`. The CI workflow
(`.github/workflows/ci.yml`) runs the same command on every push and uploads both reports.

| Test class | Tests | What it covers |
|---|---:|---|
| `RateLimiterContractTest` | 11 | Behaviour shared by all four algorithms: exact limit, result fields, honest `retryAfter`, recovery, key independence, idle eviction, automatic cleanup, key cap, input validation |
| `FixedWindowRateLimiterTest` | 6 | Boundary, rollover, aligned windows, the 2x boundary burst, retry-after, steady traffic |
| `SlidingWindowLogRateLimiterTest` | 6 | Boundary, no boundary burst, gradual sliding, denied requests not logged, ring buffer growth and wrap-around |
| `SlidingWindowCounterRateLimiterTest` | 7 | Weighted estimate, no boundary burst, skipped windows, exact retry-after, burst vs steady |
| `TokenBucketRateLimiterTest` | 7 | Burst then deny, refill rate (1 token / 100 ms), fractional refill, capacity cap, backwards clock |
| `RateLimiterConcurrencyTest` | 4 | **100 threads on one key** never exceed the limit (frozen clock: exactly the limit; real clock: ≤ limit), many keys, eviction racing with traffic |
| `RateLimiterRegistryTest` | 6 | Per-route rules, per-client multipliers, sweeping, validation |
| `Base62Test` | 5 | Encoding, round trip, invalid input, random codes |
| `UrlValidatorTest` | 8 | 14 accepted and 105 rejected URLs: schemes, credentials, localhost, private/reserved IPv4, decimal/hex/octal/short IPv4, IPv6 (mapped, NAT64, 6to4, ULA, link-local), DNS mode |
| `LinkServiceTest` | 13 | Real SQLite: code collisions, alias rules, expiry, negative cache, daily click aggregation |
| `ShortenerIntegrationTest` | 12 | MockMvc: shorten, redirect (302), stats, expiry (410), invalid input (400), 25 SSRF payloads, headers, static files |
| `RateLimitIntegrationTest` | 12 | MockMvc: 429 + `Retry-After` + `X-RateLimit-Remaining`, per-IP, per-route, API key multiplier, fake keys ignored, recovery over time |
| `ClientIpTest` | 7 | Client IP behind proxies: hop counting, forged prefixes ignored, fallbacks, IPv6 |
| `BenchmarkReportTest` | 3 | Markdown rendering of benchmark results |
| **Total** | **107** | |

Time-dependent tests use a controllable clock (`MutableClock`), so none of them sleep or depend on wall-clock timing.

## Benchmarks

* **JMH** (`RateLimiterBenchmark`): ops/s of each algorithm, single-threaded and with one thread per CPU, for one hot key
  and for 262,144 keys. Run `scripts/run-benchmarks.sh` (or `--quick` for a minute-long smoke run). It rewrites the results table
  in [`BENCHMARKS.md`](BENCHMARKS.md) with your machine's numbers, date, JVM, OS and CPU count.
* On **Windows PowerShell** use `scripts\run-benchmarks.ps1` (add `-Quick` for a short run).
* **No numbers are included in this repository.** `BENCHMARKS.md` contains clearly marked `<YOUR MEASUREMENT>`
  placeholders by design; throughput depends on your hardware.

## Load testing with k6

[k6](https://k6.io/) is free and open source. Install: `brew install k6` (macOS), `choco install k6` or `winget install k6`
(Windows), a `.deb`/`.rpm` from the [k6 install docs](https://grafana.com/docs/k6/latest/set-up/install-k6/) (Linux), or run
it in Docker without installing: `docker run --rm -i --network host grafana/k6 run - < load-test/redirect.js`.

```bash
# 1. Start the app with the per-client limits lifted, so you measure the application and not the limiter
java -jar target/throttlelink-1.0.0.jar --spring.profiles.active=loadtest

# 2. Hot path: redirects served from the cache (ramps 0 -> 100 VUs over 130 s)
k6 run load-test/redirect.js
k6 run -e PEAK_VUS=300 -e BASE_URL=http://localhost:8080 load-test/redirect.js

# 3. Write path: creates links (ramps 0 -> 50 VUs)
k6 run load-test/shorten.js

# 4. Watch the limiter instead: start the app normally and expect 429s
k6 run -e EXPECT_429=true load-test/shorten.js
```

Thresholds fail the run (non-zero exit) when `http_req_failed` ≥ 1%, p95 latency exceeds 150 ms (redirect) / 300 ms
(shorten), or the check success rate drops below 99%. The thresholds are starting points, not claims: tune them for
your hardware. Record your results in `BENCHMARKS.md`.

## Design decisions

* **Filter, not interceptor.** A servlet filter rejects before any MVC machinery runs, which is cheapest for
  abusive traffic and also covers unknown paths and 404 probes.
* **Core without Spring.** The limiter package depends only on the JDK, so it can be unit tested with a fake clock, benchmarked
  with JMH and reused elsewhere.
* **Per-key `synchronized` over lock-free CAS loops.** The critical sections are a few arithmetic operations on one
  object, uncontended across keys; this is simpler to get *exactly* right (multi-field updates, token bucket doubles,
  ring buffer) than packing state into atomics. JMH numbers are yours to check.
* **Default algorithm: sliding window counter.** O(1) memory without the fixed window's boundary burst.
* **Aligned windows.** Fixed and counter windows align to the clock rather than to each client's first request; this
  keeps state tiny and makes behaviour deterministic.
* **Denied requests don't count.** In the log algorithm, rejected requests are not recorded, so a client hammering a
  closed door is not locked out for longer.
* **SQLite with one pooled connection, WAL mode.** SQLite has one writer anyway. Redirects never touch it on a cache
  hit, and clicks are batched, so a single connection is not the bottleneck. H2 was not needed.
* **Clicks are buffered.** Counted in memory per (code, UTC day) and written in one transaction every second, before stats
  reads (so stats are fresh) and on shutdown. Cost: a hard crash loses up to ~1 s of clicks.
* **Collision handling without exceptions.** `INSERT OR IGNORE` + update count decides atomically whether a code was
  free. After 5 collisions the generated code grows by one character; after 10 attempts creation fails with a 500.
  Codes come from a `SecureRandom`, so they cannot be enumerated.
* **Caffeine in front of SQLite**, plus a short-lived *negative* cache so scans for random codes do not reach the
  database. Links are immutable, so cached entries cannot go stale; expiry is re-checked on every request.
* **Expired aliases stay reserved**, so a custom alias cannot be re-pointed after expiry (and a 410 stays a 410).
* **URL validation is about abuse, not fetching.** The server never fetches targets. The validator still blocks
  loopback, private, link-local (cloud metadata), CGNAT, multicast, reserved and documentation ranges, credentials in
  URLs, single-label and internal-suffix hostnames, and parses IPs in *every* notation (decimal `2130706433`, hex
  `0x7f000001`, octal `0177.0.0.1`, short `127.1`, IPv4-mapped/NAT64/6to4 IPv6) by hand, without DNS. DNS resolution
  (`validation.resolve-dns`) is off by default: it adds latency and a network dependency and is inherently racy
  (DNS rebinding), so it is defence in depth for a future fetcher, not a guarantee. Hostnames that merely *resolve* to
  private addresses (e.g. `127.0.0.1.nip.io`) are therefore accepted when it is off. Internationalised domains must be given as punycode.
* **Unknown API keys never get their own bucket** (see Configuration).
* **Everything not explicitly exempt is limited**, so a path-trick cannot produce an unlimited route.

## Limitations

Please read these before relying on the limiter in production.

* **Single node only.** Limiter state lives in this JVM's memory. Running *N* instances multiplies every limit by up to
  *N* (each node counts separately), and a load balancer without sticky routing makes limits fuzzy.
* **Limiter state is not persistent.** A restart forgets all counters; clients get fresh budgets.
* **Not distributed, no shared state, no coordination.** SQLite is a single local file as well, so the whole app is
  single-node by design (it is a demo-scale system, not a horizontally scalable service).
* **IP-based limiting has the usual weaknesses**: clients behind one NAT share a budget, and an IPv6 user can rotate
  addresses within a /64 (limits are per full address; aggregating by /64 would be a straightforward improvement).
* **Sliding window counter is an approximation**; sliding window log is exact but its memory grows with the limit.
* **Clicks can be lost** (up to one flush interval) on a crash; click counts are not de-duplicated or bot-filtered.
* **No authentication or ownership of links**: anyone can create links and view any link's stats if they know the
  code. There is no delete/edit.
* **Redirect safety.** Links can point to any public site, including malicious ones; there is no reputation check.
* **Hosted demos on free tiers lose data** when the platform wipes the disk (see [Live demo and hosting](#live-demo-and-hosting)).

## Going distributed with Redis

To enforce one limit across several instances, move the per-key state from the JVM heap into Redis and make each
decision **atomic on the server** with a Lua script (Redis runs a script without interleaving other commands, so there is
no read-modify-write race between nodes):

* **Fixed window:** `INCR rl:{key}:{windowId}` and, on the first increment, `PEXPIRE` it to the window length. Allow if
  the result ≤ limit. (Single command pair; use a script so `INCR` and `PEXPIRE` are one step.)
* **Sliding window log:** a sorted set per key. In one script: `ZREMRANGEBYSCORE key 0 (now-W)`, `ZCARD`, and if below
  the limit `ZADD key now member` + `PEXPIRE key W`. Memory is O(limit) per key *in Redis*.
* **Sliding window counter:** two keys (current and previous window) read with `GET`, weighted exactly as in
  `SlidingWindowCounterRateLimiter`, then `INCR` the current key, all in one script.
* **Token bucket:** a hash `{tokens, ts}` per key: the script reads it, refills using the time passed, takes a token if available, writes
  it back and sets a TTL of about two windows (the equivalent of idle-key cleanup).

Practical notes: use **Redis server time** (`TIME` inside the script) rather than each node's clock so skewed clocks cannot
distort windows; give every key a TTL so idle keys disappear on their own; hash-tag keys (`{client}`) if you use Redis
Cluster so a script's keys land on one slot; decide what happens when Redis is down (fail open with a small local
fallback limiter is the usual choice for a public redirect path); and keep a short-lived local pre-check or cache
to avoid a network round trip for clearly-over-limit clients. Because `RateLimiter` is an interface, the change is a new
`RedisRateLimiter implements RateLimiter` plus a branch in `RateLimiters.create`; the filter, registry and tests keep
working. Moving link storage off SQLite (for example to PostgreSQL) and using a shared cache would be the other two steps to a
horizontally scalable deployment.

## Project layout

```
pom.xml                          Maven build (Spring Boot 3.3, JaCoCo, JMH in test scope)
src/main/java/com/throttlelink/
  ratelimit/                     framework-free limiter core
  link/                          shortener domain
  web/                           filter, controller, error mapping
  config/                        properties and wiring
src/main/resources/              application.yml, application-loadtest.yml, static/ front-end
src/test/java/...                unit, concurrency, integration tests and the JMH benchmark (bench/)
load-test/                       k6 scripts
scripts/run-benchmarks.sh|.ps1   runs JMH, writes BENCHMARKS.md (bash / PowerShell)
BENCHMARKS.md                    placeholders for YOUR measurements
Dockerfile, docker-compose.yml   container build and run
render.yaml                      one-click Render blueprint (free tier demo)
docs/                            static project page for GitHub Pages
.github/workflows/ci.yml         build + test on push
```

## License

MIT, see [LICENSE](LICENSE).
