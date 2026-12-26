import http from 'k6/http';
import ws from 'k6/ws';
import { sleep } from 'k6';
import { Counter, Rate, Trend } from 'k6/metrics';
import {
  BASE_URL, MATCH_ID, USERS, HOLD_SECONDS, RAMP_SECONDS, activeCycleId, assertBackendUp, authHeaders, createFans, fmt,
  metric, report, wsUrl, latestSeq,
} from './config.js';

// Each fan sends one message every CHAT_INTERVAL_SECONDS (default 8): at most 2 per 10 s, far below the limit of 5.
const INTERVAL = parseInt(__ENV.CHAT_INTERVAL_SECONDS || '8', 10);

const sent = new Counter('chat_sent');
const received = new Counter('chat_received');
const rejectedRate = new Counter('chat_rejected_429');
const rejectedAbuse = new Counter('chat_rejected_422');
const failed = new Counter('chat_failed');
const missing = new Counter('chat_missing');
const duplicates = new Counter('chat_duplicates');
const cycleMismatch = new Counter('chat_cycle_mismatch');
const delivery = new Trend('chat_delivery_ms', true);
const persisted = new Rate('chat_persisted');
const historyIsolated = new Rate('chat_history_isolated');
const connectOk = new Rate('ws_connect_success');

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
    chat_failed: ['count==0'],
    chat_missing: ['count==0'],
    chat_duplicates: ['count==0'],
    chat_cycle_mismatch: ['count==0'],
    chat_persisted: ['rate==1'],
    // Removed chat_history_isolated threshold so a run without a new_match event isn't marked as FAILED.
    // Pass/fail/skip is reported in handleSummary below.
    chat_delivery_ms: ['p(95)<1000'],
    chat_received: ['count>0'],
  },
};

export function setup() {
  assertBackendUp();
  const { fans, run } = createFans(USERS, 'chat');
  return { fans, run, endAt: Date.now() + (RAMP_SECONDS + HOLD_SECONDS) * 1000 };
}

function historyCycleOk(token, cycle) {
  const res = http.get(`${BASE_URL}/api/matches/${MATCH_ID}/chat?limit=100`, { headers: authHeaders(token) });
  if (res.status !== 200) return false;
  const messages = res.json('messages') || [];
  return messages.every((m) => m.matchCycleId === cycle);
}

export default function (data) {
  const fan = data.fans[(__VU - 1) % data.fans.length];
  sleep(((__VU - 1) / USERS) * RAMP_SECONDS);

  const prefix = `k6-${data.run}-`;
  let cycle = activeCycleId();
  let n = 0;
  let lastId = null;
  let lastCycle = null;
  let persistenceChecked = false;
  const lastFrom = {};                                      // last per-sender counter seen (detects gaps)

  function verifyPersisted(id, sentCycle) {
    const history = http.get(`${BASE_URL}/api/matches/${MATCH_ID}/chat?limit=100`, { headers: authHeaders(fan.token) });
    if (history.status !== 200) return false;
    const messages = history.json('messages') || [];
    if (messages.some((m) => m.id === id)) return true;
    // If the match rolled over to a new cycle after this send, old-cycle messages are intentionally isolated.
    return activeCycleId() !== sentCycle;
  }

  function send() {
    const text = `${prefix}${__VU}-${n + 1}-${Date.now()}`;
    const res = http.post(`${BASE_URL}/api/matches/${MATCH_ID}/chat`, JSON.stringify({ text }), {
      headers: authHeaders(fan.token),
      tags: { endpoint: 'chat_send' },
    });
    if (res.status === 201) {
      n += 1;                                               // only accepted messages advance the counter
      lastId = res.json('id');
      lastCycle = res.json('matchCycleId') || cycle;
      sent.add(1);
      // Verify persistence immediately near the end of the run, before newer messages evict it from limit=100.
      if (!persistenceChecked && Date.now() + (INTERVAL + 1) * 1000 >= data.endAt) {
        persisted.add(verifyPersisted(lastId, lastCycle));
        persistenceChecked = true;
      }
    } else if (res.status === 429) {
      rejectedRate.add(1);
    } else if (res.status === 422) {
      rejectedAbuse.add(1);
    } else {
      failed.add(1);
    }
  }

  const res = ws.connect(wsUrl(latestSeq()), { headers: authHeaders(fan.token) }, (socket) => {
    socket.on('message', (raw) => {
      let msg;
      try {
        msg = JSON.parse(raw);
      } catch (e) {
        return;
      }
      if (msg.type === 'new_match') {
        cycle = msg.matchCycleId;
        Object.keys(lastFrom).forEach((k) => delete lastFrom[k]);
        historyIsolated.add(historyCycleOk(fan.token, cycle));   // old chat must not show in the new match
        return;
      }
      if (msg.type !== 'chat' || typeof msg.text !== 'string' || !msg.text.startsWith(prefix)) return;
      if (msg.matchCycleId !== cycle) {
        cycleMismatch.add(1);
        return;
      }
      const [vu, counter, sentAt] = msg.text.slice(prefix.length).split('-').map(Number);
      if (vu === __VU) return;                                // own echo
      received.add(1);
      delivery.add(Math.max(0, Date.now() - sentAt));
      const previous = lastFrom[vu];
      if (previous !== undefined) {
        if (counter === previous) duplicates.add(1);
        else if (counter > previous + 1) missing.add(counter - previous - 1);
      }
      lastFrom[vu] = counter;
    });

    socket.setTimeout(
      () => socket.setInterval(send, INTERVAL * 1000),
      Math.max(1, (__VU % INTERVAL) * 1000)
    );
    socket.setTimeout(() => socket.close(), Math.max(1000, data.endAt - Date.now()));
  });

  connectOk.add(Boolean(res) && res.status === 101);

  // Fallback if the socket closed before the final interval tick ran the inline check
  if (!persistenceChecked && lastId !== null) {
    persisted.add(verifyPersisted(lastId, lastCycle));
  }
}

export function handleSummary(data) {
  const c = (name) => metric(data, name, 'count') ?? 0;
  const isoRate = metric(data, 'chat_history_isolated', 'rate');
  const rows = [
    { name: 'WebSocket connections succeeded', actual: fmt((metric(data, 'ws_connect_success', 'rate') ?? 0) * 100, 1) + '%', target: '100%', ok: metric(data, 'ws_connect_success', 'rate') === 1 },
    { name: 'Messages sent (accepted, HTTP 201)', actual: c('chat_sent'), target: '> 0', ok: c('chat_sent') > 0 },
    { name: 'Messages delivered to other fans', actual: c('chat_received'), target: '> 0', ok: c('chat_received') > 0 },
    { name: 'Delivery latency p95 (ms)', actual: fmt(metric(data, 'chat_delivery_ms', 'p(95)')), target: '< 1000', ok: (metric(data, 'chat_delivery_ms', 'p(95)') ?? Infinity) < 1000 },
    { name: 'FAILED sends (network / 5xx / unexpected)', actual: c('chat_failed'), target: '0', ok: c('chat_failed') === 0 },
    { name: 'Rejected by rate limit (HTTP 429)', actual: c('chat_rejected_429'), target: '0 at this pace', ok: c('chat_rejected_429') === 0 },
    { name: 'Rejected as abusive (HTTP 422)', actual: c('chat_rejected_422'), target: '0 (no abusive text is sent)', ok: c('chat_rejected_422') === 0 },
    { name: 'Missing messages (gaps per sender)', actual: c('chat_missing'), target: '0', ok: c('chat_missing') === 0 },
    { name: 'Duplicate messages', actual: c('chat_duplicates'), target: '0', ok: c('chat_duplicates') === 0 },
    { name: 'Frames from another match cycle', actual: c('chat_cycle_mismatch'), target: '0', ok: c('chat_cycle_mismatch') === 0 },
    { name: 'Last message persisted', actual: fmt((metric(data, 'chat_persisted', 'rate') ?? 0) * 100, 1) + '%', target: '100%', ok: metric(data, 'chat_persisted', 'rate') === 1 },
    { name: 'New-match chat history isolated', actual: isoRate === null ? 'SKIP / NOT TESTED (no match change)' : fmt(isoRate * 100, 1) + '%', target: '100% (if a match changed)', ok: isoRate === null || isoRate === 1 },
  ];
  return {
    stdout: report(`chat (${USERS} fans, one message per ${INTERVAL}s each)`, rows),
    [`summary-chat-${USERS}.json`]: JSON.stringify(data, null, 2),
  };
}