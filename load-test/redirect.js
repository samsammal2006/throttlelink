// k6 load test for GET /{code} (the hot path: cache hit + 302).
//
//   # 1. start the app WITHOUT per-client limits so you measure the app, not the limiter:
//   java -jar target/throttlelink-1.0.0.jar --spring.profiles.active=loadtest
//   # 2. run:
//   k6 run load-test/redirect.js
//   k6 run -e BASE_URL=http://localhost:8080 -e PEAK_VUS=200 load-test/redirect.js
//
// Against the default profile you will (correctly) see 429s, and the thresholds below will fail: that is the
// rate limiter doing its job. Use load-test/shorten.js with the default profile to look at 429 behaviour.
import http from 'k6/http';
import { check } from 'k6';
import { Counter } from 'k6/metrics';

const BASE_URL = __ENV.BASE_URL || 'http://localhost:8080';
const PEAK_VUS = parseInt(__ENV.PEAK_VUS || '100', 10);
const LINKS = parseInt(__ENV.LINKS || '50', 10);

const rateLimited = new Counter('rate_limited_responses');

export const options = {
  scenarios: {
    redirects: {
      executor: 'ramping-vus',
      startVUs: 0,
      stages: [
        { duration: '20s', target: Math.max(1, Math.round(PEAK_VUS / 4)) },
        { duration: '30s', target: Math.max(1, Math.round(PEAK_VUS / 2)) },
        { duration: '60s', target: PEAK_VUS },
        { duration: '20s', target: 0 },
      ],
      gracefulRampDown: '10s',
    },
  },
  thresholds: {
    // 302 is the only expected status (see setResponseCallback below), so 429/5xx count as failures.
    http_req_failed: ['rate<0.01'],
    http_req_duration: ['p(95)<150', 'p(99)<400'],
    checks: ['rate>0.99'],
  },
};

// Redirects are the answer we are measuring: never follow them (that would load the target site).
http.setResponseCallback(http.expectedStatuses(302));

export function setup() {
  const codes = [];
  for (let i = 0; i < LINKS; i++) {
    const res = http.post(
      `${BASE_URL}/api/shorten`,
      JSON.stringify({ url: `https://example.com/loadtest/${Date.now()}-${i}` }),
      { headers: { 'Content-Type': 'application/json' }, responseCallback: http.expectedStatuses(201) },
    );
    if (res.status !== 201) {
      throw new Error(`setup failed: POST /api/shorten -> ${res.status} ${res.body}. ` +
        'Start the app with --spring.profiles.active=loadtest so the limiter does not block setup.');
    }
    codes.push(res.json('code'));
  }
  return { codes };
}

export default function (data) {
  const code = data.codes[Math.floor(Math.random() * data.codes.length)];
  const res = http.get(`${BASE_URL}/${code}`, { redirects: 0 });
  if (res.status === 429) {
    rateLimited.add(1);
  }
  check(res, {
    'status is 302': (r) => r.status === 302,
    'has Location header': (r) => !!r.headers['Location'],
  });
}
