// k6 load test for POST /api/shorten (DB write path + validation + rate limiter).
//
//   # lift the per-client limits to measure raw throughput:
//   java -jar target/throttlelink-1.0.0.jar --spring.profiles.active=loadtest
//   k6 run load-test/shorten.js
//
//   # or run against the default profile to watch the limiter work: 429s are then EXPECTED.
//   # Set EXPECT_429=true so they are not counted as errors and Retry-After is verified.
//   k6 run -e EXPECT_429=true load-test/shorten.js
//
// Options (environment): BASE_URL, PEAK_VUS, API_KEY (sent as X-API-Key), EXPECT_429.
import http from 'k6/http';
import { check, sleep } from 'k6';
import { Counter, Rate } from 'k6/metrics';

const BASE_URL = __ENV.BASE_URL || 'http://localhost:8080';
const PEAK_VUS = parseInt(__ENV.PEAK_VUS || '50', 10);
const EXPECT_429 = (__ENV.EXPECT_429 || 'false') === 'true';
const API_KEY = __ENV.API_KEY || '';

const created = new Counter('links_created');
const limited = new Counter('rate_limited_responses');
const retryAfterPresent = new Rate('retry_after_present_on_429');

export const options = {
  scenarios: {
    shorten: {
      executor: 'ramping-vus',
      startVUs: 0,
      stages: [
        { duration: '15s', target: Math.max(1, Math.round(PEAK_VUS / 5)) },
        { duration: '30s', target: Math.max(1, Math.round(PEAK_VUS / 2)) },
        { duration: '45s', target: PEAK_VUS },
        { duration: '15s', target: 0 },
      ],
      gracefulRampDown: '10s',
    },
  },
  thresholds: {
    // 201 is expected; 429 is expected only when EXPECT_429=true (see callback below). 4xx/5xx otherwise fail.
    http_req_failed: ['rate<0.01'],
    http_req_duration: ['p(95)<300', 'p(99)<800'],
    checks: ['rate>0.99'],
    ...(EXPECT_429 ? { retry_after_present_on_429: ['rate==1'] } : {}),
  },
};

http.setResponseCallback(http.expectedStatuses(201, ...(EXPECT_429 ? [429] : [])));

export default function () {
  const headers = { 'Content-Type': 'application/json' };
  if (API_KEY) {
    headers['X-API-Key'] = API_KEY;
  }
  const payload = JSON.stringify({
    url: `https://example.com/loadtest/${__VU}/${__ITER}/${Date.now()}`,
  });

  const res = http.post(`${BASE_URL}/api/shorten`, payload, { headers });

  if (res.status === 429) {
    limited.add(1);
    retryAfterPresent.add(!!res.headers['Retry-After']);
    check(res, {
      '429 carries Retry-After': (r) => !!r.headers['Retry-After'],
      '429 carries X-RateLimit-Remaining: 0': (r) => r.headers['X-Ratelimit-Remaining'] === '0',
    });
    // Behave like a polite client: wait what the server asked for (capped so the test keeps moving).
    sleep(Math.min(parseInt(res.headers['Retry-After'] || '1', 10), 2));
    return;
  }

  const ok = check(res, {
    'status is 201': (r) => r.status === 201,
    'has code': (r) => !!r.json('code'),
    'has X-RateLimit-Remaining': (r) => r.headers['X-Ratelimit-Remaining'] !== undefined,
  });
  if (ok) {
    created.add(1);
  }
}
