import http from 'k6/http';
import { check, sleep } from 'k6';
import {
  BASE_URL, MATCH_ID, USERS, HOLD_SECONDS, RAMP_SECONDS, assertBackendUp, authHeaders, createFans, fmt, metric, report,
} from './config.js';

const ENDPOINTS = ['health', 'matches', 'scorecard', 'balls_last', 'balls_since0', 'leaderboard', 'my_predictions'];

const thresholds = {
  http_req_failed: ['rate<0.01'],
  http_req_duration: ['p(95)<500'],
};
ENDPOINTS.forEach((name) => {
  thresholds[`http_req_duration{endpoint:${name}}`] = ['p(95)<500'];
});

export const options = {
  scenarios: {
    api: {
      executor: 'ramping-vus',
      startVUs: 0,
      stages: [
        { duration: `${RAMP_SECONDS}s`, target: USERS },
        { duration: `${HOLD_SECONDS}s`, target: USERS },
        { duration: '5s', target: 0 },
      ],
      gracefulRampDown: '10s',
    },
  },
  setupTimeout: '300s',
  thresholds,
};

export function setup() {
  assertBackendUp();
  return createFans(Math.min(USERS, 20), 'api');
}

function get(path, endpoint, headers) {
  const res = http.get(`${BASE_URL}${path}`, { headers, tags: { endpoint } });
  check(res, { [`${endpoint} is 200`]: (r) => r.status === 200 });
  return res;
}

export default function (data) {
  const fan = data.fans[(__VU - 1) % data.fans.length];
  const auth = authHeaders(fan.token);

  get('/api/health', 'health');
  get('/api/matches', 'matches');
  get(`/api/matches/${MATCH_ID}/scorecard`, 'scorecard');
  get(`/api/matches/${MATCH_ID}/balls?last=60`, 'balls_last');
  get(`/api/matches/${MATCH_ID}/balls?since=0`, 'balls_since0');
  get(`/api/matches/${MATCH_ID}/leaderboard`, 'leaderboard');
  get(`/api/matches/${MATCH_ID}/predictions/my`, 'my_predictions', auth);   // needs a logged-in fan

  sleep(1);
}

export function handleSummary(data) {
  const rows = [
    { name: 'HTTP error rate', actual: fmt((metric(data, 'http_req_failed', 'rate') ?? 1) * 100, 2) + '%', target: '< 1%', ok: (metric(data, 'http_req_failed', 'rate') ?? 1) < 0.01 },
    { name: 'Overall p95 (ms)', actual: fmt(metric(data, 'http_req_duration', 'p(95)')), target: '< 500', ok: (metric(data, 'http_req_duration', 'p(95)') ?? Infinity) < 500 },
    { name: 'Throughput (requests/s)', actual: fmt(metric(data, 'http_reqs', 'rate')), target: 'informational', ok: true },
    { name: 'Total requests', actual: metric(data, 'http_reqs', 'count'), target: 'informational', ok: true },
  ];
  ENDPOINTS.forEach((name) => {
    const p95 = metric(data, `http_req_duration{endpoint:${name}}`, 'p(95)');
    rows.push({ name: `p95 ${name} (ms)`, actual: fmt(p95), target: '< 500', ok: p95 !== null && p95 < 500 });
  });
  return { stdout: report(`API load (${USERS} users, ${HOLD_SECONDS}s)`, rows), [`summary-api-${USERS}.json`]: JSON.stringify(data, null, 2) };
}