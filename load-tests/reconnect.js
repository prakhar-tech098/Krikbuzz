import http from 'k6/http';
import ws from 'k6/ws';
import { sleep } from 'k6';
import { Counter, Rate } from 'k6/metrics';
import {
  BASE_URL, MATCH_ID, activeCycleId, assertBackendUp, authHeaders, createFans, latestSeq, metric, report, wsUrl,
} from './config.js';

const VUS = parseInt(__ENV.RECONNECT_VUS || '5', 10);
const LISTEN_SECONDS = parseInt(__ENV.LISTEN_SECONDS || '10', 10);
const OFFLINE_SECONDS = parseInt(__ENV.OFFLINE_SECONDS || '10', 10);

const replayOk = new Rate('reconnect_replay_ok');
const hadMissedBalls = new Rate('reconnect_had_missed_balls');
const replayMissing = new Counter('replay_missing');
const replayDuplicates = new Counter('replay_duplicates');
const replayOutOfOrder = new Counter('replay_out_of_order');
const replayedBalls = new Counter('replayed_balls');
const skippedCycleChange = new Counter('reconnect_skipped_cycle_change');

export const options = {
  scenarios: {
    reconnect: { executor: 'per-vu-iterations', vus: VUS, iterations: 1, maxDuration: '5m' },
  },
  setupTimeout: '120s',
  thresholds: {
    reconnect_replay_ok: ['rate==1'],
    reconnect_had_missed_balls: ['rate==1'],
    replay_missing: ['count==0'],
    replay_duplicates: ['count==0'],
    replay_out_of_order: ['count==0'],
  },
};

export function setup() {
  assertBackendUp();
  return createFans(VUS, 'reconnect');
}

function listen(url, token, milliseconds) {
  const frames = [];
  const res = ws.connect(url, { headers: authHeaders(token) }, (socket) => {
    socket.on('message', (raw) => {
      try {
        frames.push(JSON.parse(raw));
      } catch (e) {
        // ignore
      }
    });
    socket.setTimeout(() => socket.close(), milliseconds);
  });
  return { frames, connected: Boolean(res) && res.status === 101 };
}

export default function (data) {
  const fan = data.fans[(__VU - 1) % data.fans.length];

  // 1. connected fan: record the last received sequence number
  const cycleBefore = activeCycleId();
  const first = listen(wsUrl(latestSeq()), fan.token, LISTEN_SECONDS * 1000);
  const seenBalls = first.frames.filter((f) => f.type === 'ball');
  if (!first.connected || seenBalls.length === 0) {
    replayOk.add(false);
    return;
  }
  const lastSeq = seenBalls[seenBalls.length - 1].seq;

  // 2. offline while the match goes on
  sleep(OFFLINE_SECONDS);

  // 3. what the server holds after lastSeq right now = what the fan must be replayed
  const restRes = http.get(`${BASE_URL}/api/matches/${MATCH_ID}/balls?since=${lastSeq}`);
  const expected = restRes.status === 200 ? restRes.json('balls').map((b) => b.seq) : [];
  const cycleAfter = activeCycleId();
  hadMissedBalls.add(expected.length > 0);

  // 4. reconnect with since=<lastSeq>
  const second = listen(wsUrl(lastSeq), fan.token, 6000);
  const replay = second.frames.filter((f) => f.type === 'ball');
  const seqs = replay.map((f) => f.seq);
  replayedBalls.add(seqs.length);

  let ok = second.connected;
  const unique = new Set(seqs);
  const dupes = seqs.length - unique.size;
  if (dupes > 0) { replayDuplicates.add(dupes); ok = false; }
  for (let i = 1; i < seqs.length; i++) {
    if (seqs[i] <= seqs[i - 1]) { replayOutOfOrder.add(1); ok = false; }
  }
  if (seqs.some((s) => s <= lastSeq)) { replayOutOfOrder.add(1); ok = false; }

  const cycleChanged = cycleBefore !== cycleAfter || second.frames.some((f) => f.type === 'new_match');
  if (cycleChanged) {
    // a new match started while offline: by design the old match's remaining balls are never replayed
    skippedCycleChange.add(1);
  } else {
    // every missed ball must be replayed, first and in order
    expected.forEach((seq, i) => {
      if (seqs[i] !== seq) { replayMissing.add(1); ok = false; }
    });
    for (let i = 1; i < seqs.length; i++) {
      if (seqs[i] !== seqs[i - 1] + 1) { replayMissing.add(seqs[i] - seqs[i - 1] - 1); ok = false; }
    }
  }
  replayOk.add(ok);
}

export function handleSummary(data) {
  const c = (name) => metric(data, name, 'count') ?? 0;
  const rows = [
    { name: 'Reconnect replays fully correct', actual: ((metric(data, 'reconnect_replay_ok', 'rate') ?? 0) * 100).toFixed(1) + '%', target: '100%', ok: metric(data, 'reconnect_replay_ok', 'rate') === 1 },
    { name: 'Runs where balls were missed while offline', actual: ((metric(data, 'reconnect_had_missed_balls', 'rate') ?? 0) * 100).toFixed(1) + '%', target: '100% (else the test proved nothing)', ok: metric(data, 'reconnect_had_missed_balls', 'rate') === 1 },
    { name: 'Missed balls not replayed', actual: c('replay_missing'), target: '0', ok: c('replay_missing') === 0 },
    { name: 'Duplicate balls on replay', actual: c('replay_duplicates'), target: '0', ok: c('replay_duplicates') === 0 },
    { name: 'Out-of-order balls on replay', actual: c('replay_out_of_order'), target: '0', ok: c('replay_out_of_order') === 0 },
    { name: 'Balls replayed in total', actual: c('replayed_balls'), target: '> 0', ok: c('replayed_balls') > 0 },
    { name: 'Runs skipped (match changed while offline)', actual: c('reconnect_skipped_cycle_change'), target: 'informational', ok: true },
  ];
  return { stdout: report(`reconnect replay (${VUS} fans, offline ${OFFLINE_SECONDS}s)`, rows), 'summary-reconnect.json': JSON.stringify(data, null, 2) };
}