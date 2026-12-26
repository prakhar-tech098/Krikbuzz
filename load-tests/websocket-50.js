import ws from 'k6/ws';
import { sleep } from 'k6';
import { Counter, Rate, Trend } from 'k6/metrics';
import {
  USERS, HOLD_SECONDS, RAMP_SECONDS, assertBackendUp, authHeaders, createFans, fmt, latestSeq, metric, report, wsUrl,
} from './config.js';

const connectOk = new Rate('ws_connect_success');
const connectFailures = new Counter('ws_connect_failures');
const ballsReceived = new Counter('balls_received');
const duplicates = new Counter('ball_duplicates');
const outOfOrder = new Counter('ball_out_of_order');
const missing = new Counter('ball_missing');
const matchEvents = new Counter('match_events');
const latency = new Trend('ball_latency_ms', true);
const clientLastSeq = new Trend('client_last_seq');
const clientBallCount = new Trend('client_ball_count');

export const options = {
  scenarios: {
    fans: {
      executor: 'per-vu-iterations',
      vus: USERS,
      iterations: 1,
      maxDuration: `${RAMP_SECONDS + HOLD_SECONDS + 90}s`,
    },
  },
  setupTimeout: '300s',
  thresholds: {
    ws_connect_success: ['rate==1'],
    ball_latency_ms: ['p(99)<1000'],
    ball_duplicates: ['count==0'],
    ball_out_of_order: ['count==0'],
    ball_missing: ['count==0'],
    balls_received: ['count>0'],
  },
};

export function setup() {
  assertBackendUp();
  const { fans, run } = createFans(USERS, 'ws');
  // every fan stops listening at the same instant so their last sequence numbers can be compared
  return { fans, run, endAt: Date.now() + (RAMP_SECONDS + HOLD_SECONDS) * 1000 };
}

export default function (data) {
  const fan = data.fans[(__VU - 1) % data.fans.length];
  sleep(((__VU - 1) / USERS) * RAMP_SECONDS);              // gradual ramp-up of connections

  const since = latestSeq();
  let last = since;
  let count = 0;

  const res = ws.connect(wsUrl(since), { headers: authHeaders(fan.token) }, (socket) => {
    socket.on('message', (raw) => {
      const now = Date.now();
      let msg;
      try {
        msg = JSON.parse(raw);
      } catch (e) {
        return;
      }
      if (msg.type === 'ball') {
        if (msg.seq <= last) {
          (msg.seq === last ? duplicates : outOfOrder).add(1);
          return;
        }
        if (msg.seq !== last + 1) missing.add(msg.seq - last - 1);
        last = msg.seq;
        count += 1;
        ballsReceived.add(1);
        if (msg.createdAtMs) latency.add(Math.max(0, now - msg.createdAtMs));
      } else if (msg.type === 'match_completed' || msg.type === 'new_match') {
        matchEvents.add(1);
      }
    });
    socket.setTimeout(() => socket.close(), Math.max(1000, data.endAt - Date.now()));
  });

  const ok = Boolean(res) && res.status === 101;
  connectOk.add(ok);
  if (!ok) connectFailures.add(1);
  clientLastSeq.add(last);
  clientBallCount.add(count);
}

export function handleSummary(data) {
  const spread = (metric(data, 'client_last_seq', 'max') ?? 0) - (metric(data, 'client_last_seq', 'min') ?? 0);
  const rows = [
    { name: 'WebSocket connections succeeded', actual: fmt((metric(data, 'ws_connect_success', 'rate') ?? 0) * 100, 1) + '% (failures: ' + (metric(data, 'ws_connect_failures', 'count') ?? 0) + ')', target: '100% of ' + USERS, ok: metric(data, 'ws_connect_success', 'rate') === 1 },
    { name: 'Ball latency p95 (ms)', actual: fmt(metric(data, 'ball_latency_ms', 'p(95)')), target: '< 1000', ok: (metric(data, 'ball_latency_ms', 'p(95)') ?? Infinity) < 1000 },
    { name: 'Ball latency p99 (ms)', actual: fmt(metric(data, 'ball_latency_ms', 'p(99)')), target: '< 1000', ok: (metric(data, 'ball_latency_ms', 'p(99)') ?? Infinity) < 1000 },
    { name: 'Ball latency max (ms)', actual: fmt(metric(data, 'ball_latency_ms', 'max')), target: '< 1000 (informational)', ok: (metric(data, 'ball_latency_ms', 'max') ?? Infinity) < 1000 },
    { name: 'Duplicate balls', actual: metric(data, 'ball_duplicates', 'count') ?? 0, target: '0', ok: (metric(data, 'ball_duplicates', 'count') ?? 0) === 0 },
    { name: 'Out-of-order balls', actual: metric(data, 'ball_out_of_order', 'count') ?? 0, target: '0', ok: (metric(data, 'ball_out_of_order', 'count') ?? 0) === 0 },
    { name: 'Missing balls (gaps in seq)', actual: metric(data, 'ball_missing', 'count') ?? 0, target: '0', ok: (metric(data, 'ball_missing', 'count') ?? 0) === 0 },
    { name: 'Balls received in total', actual: metric(data, 'balls_received', 'count') ?? 0, target: '> 0', ok: (metric(data, 'balls_received', 'count') ?? 0) > 0 },
    { name: 'Spread of the last seq seen by all fans', actual: spread, target: '<= 1 ball', ok: spread <= 1 },
  ];
  const out = report(`websocket (${USERS} fans, ${HOLD_SECONDS}s)`, rows);
  return { stdout: out, [`summary-websocket-${USERS}.json`]: JSON.stringify(data, null, 2) };
}