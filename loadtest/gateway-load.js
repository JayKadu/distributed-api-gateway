// k6 load test for the gateway.
//
//   SCENARIO=throughput  (default) open-model load at RATE req/s from 200 "bench"-tier users,
//                        so nearly nothing is rate limited: measures gateway overhead + latency.
//   SCENARIO=ratelimit   one free-tier user at 50 req/s: checks the cluster-wide limit holds
//                        even though requests are spread over every gateway replica.
//
// Run inside compose:  docker compose --profile loadtest run --rm k6
//         or locally:  k6 run -e BASE_URL=http://localhost:8080 loadtest/gateway-load.js
import http from 'k6/http';
import { check } from 'k6';
import { Counter } from 'k6/metrics';
import { textSummary } from 'https://jslib.k6.io/k6-summary/0.1.0/index.js';

const BASE = __ENV.BASE_URL || 'http://localhost:8080';
const SCENARIO = __ENV.SCENARIO || 'throughput';
const RATE = Number(__ENV.RATE || 2000);
const DURATION = __ENV.DURATION || '60s';
const USERS = Number(__ENV.USERS || 200);
const ROUTES = ['/api/users/items', '/api/orders/items', '/api/products/items'];

const allowed = new Counter('gateway_allowed');
const limited = new Counter('gateway_rate_limited');

const scenarios = {
  throughput: {
    executor: 'constant-arrival-rate',
    rate: RATE,
    timeUnit: '1s',
    duration: DURATION,
    preAllocatedVUs: Math.min(1000, Math.ceil(RATE / 10)),
    maxVUs: 2000,
  },
  ratelimit: {
    executor: 'constant-arrival-rate',
    rate: 50,
    timeUnit: '1s',
    duration: '20s',
    preAllocatedVUs: 20,
    maxVUs: 100,
  },
};

export const options = {
  scenarios: { [SCENARIO]: scenarios[SCENARIO] },
  thresholds: SCENARIO === 'throughput'
    ? { http_req_failed: ['rate<0.01'], 'http_req_duration{expected_response:true}': ['p(99)<100'] }
    : {},
  summaryTrendStats: ['avg', 'min', 'med', 'p(90)', 'p(95)', 'p(99)', 'max'],
};

function login(username, tier) {
  const res = http.post(`${BASE}/auth/login`, JSON.stringify({ username, password: 'demo', tier }),
    { headers: { 'Content-Type': 'application/json' } });
  if (res.status !== 200) throw new Error(`login failed for ${username}: ${res.status} ${res.body}`);
  return res.json('accessToken');
}

export function setup() {
  const run = Date.now().toString(36);
  if (SCENARIO === 'ratelimit') return { tokens: [login(`k6-limit-${run}`, 'free')] };
  const tokens = [];
  for (let i = 0; i < USERS; i++) tokens.push(login(`k6-${run}-${i}`, 'bench'));
  return { tokens };
}

export default function (data) {
  const token = data.tokens[Math.floor(Math.random() * data.tokens.length)];
  const route = ROUTES[Math.floor(Math.random() * ROUTES.length)];
  const res = http.get(`${BASE}${route}`, {
    headers: { Authorization: `Bearer ${token}` },
    responseCallback: http.expectedStatuses(200, 429),
    tags: { route },
  });
  if (res.status === 200) allowed.add(1);
  if (res.status === 429) limited.add(1);
  check(res, { 'status is 200 or 429': (r) => r.status === 200 || r.status === 429 });
}

export function handleSummary(data) {
  const out = { stdout: textSummary(data, { indent: ' ', enableColors: true }) };
  out[`/results/${SCENARIO}-summary.json`] = JSON.stringify(data, null, 2);
  if (SCENARIO === 'ratelimit') {
    const ok = data.metrics.gateway_allowed ? data.metrics.gateway_allowed.values.count : 0;
    // free tier = 20 per 10s (burst 10, refill 2/s for token bucket). Over 20s expect ~40-50.
    out.stdout += `\n  Allowed ${ok} of ${ok + (data.metrics.gateway_rate_limited ? data.metrics.gateway_rate_limited.values.count : 0)} ` +
      `requests for one user across all replicas (free tier: 20 per 10 s).\n`;
  }
  return out;
}
