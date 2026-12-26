import http from 'k6/http';
import { fail } from 'k6';

// All configuration comes from environment variables (-e NAME=value). No secrets are stored in the scripts.
export const BASE_URL = (__ENV.BASE_URL || 'http://localhost:8080').replace(/\/$/, '');
export const WS_BASE_URL = (__ENV.WS_URL || BASE_URL.replace(/^http/, 'ws')).replace(/\/$/, '');
export const MATCH_ID = __ENV.MATCH_ID || 'demo';
export const USERS = parseInt(__ENV.USERS || '50', 10);
export const HOLD_SECONDS = parseInt(__ENV.HOLD_SECONDS || '90', 10);
export const RAMP_SECONDS = parseInt(__ENV.RAMP_SECONDS || String(Math.max(5, Math.round(USERS / 5))), 10);

const JSON_HEADERS = { 'Content-Type': 'application/json' };

function randomText(length) {
  const chars = 'abcdefghijklmnopqrstuvwxyz0123456789';
  let out = '';
  for (let i = 0; i < length; i++) out += chars.charAt(Math.floor(Math.random() * chars.length));
  return out;
}

export function authHeaders(token) {
  return { Authorization: `Bearer ${token}`, 'Content-Type': 'application/json' };
}

export function wsUrl(since) {
  return `${WS_BASE_URL}/ws?matchId=${MATCH_ID}&since=${since}`;
}

export function assertBackendUp() {
  const res = http.get(`${BASE_URL}/api/health`);
  if (res.status !== 200) {
    fail(`Backend not healthy at ${BASE_URL}: HTTP ${res.status}`);
  }
}

/** Signs up `count` throw-away fan accounts. The password comes from FAN_PASSWORD or is random per run. */
export function createFans(count, label) {
  const password = __ENV.FAN_PASSWORD || randomText(20);
  const run = randomText(6);
  const fans = [];
  for (let i = 0; i < count; i++) {
    const email = `k6-${label}-${run}-${i}@example.com`;
    const res = http.post(
      `${BASE_URL}/api/auth/signup`,
      JSON.stringify({ name: `k6 ${label} ${i}`, email, password }),
      { headers: JSON_HEADERS },
    );
    if (res.status !== 201) {
      fail(`signup failed for ${email}: HTTP ${res.status} ${res.body}`);
    }
    fans.push({ email, name: res.json('user.name'), token: res.json('token') });
  }
  return { fans, run };
}

export function latestSeq() {
  const res = http.get(`${BASE_URL}/api/matches/${MATCH_ID}/balls?last=1`);
  const balls = res.status === 200 ? res.json('balls') : [];
  return balls && balls.length > 0 ? balls[balls.length - 1].seq : 0;
}

export function activeCycleId() {
  const res = http.get(`${BASE_URL}/api/matches/${MATCH_ID}`);
  return res.status === 200 ? res.json('activeCycleId') : null;
}

// ---------------------------------------------------------------- summary helpers

export function metric(data, name, key) {
  const m = data.metrics[name];
  return m && m.values && m.values[key] !== undefined ? m.values[key] : null;
}

/** rows: [{ name, actual, target, ok }]. Prints PASS/FAIL from the numbers actually measured. */
export function report(title, rows) {
  const lines = ['', `==== ${title} ====`];
  for (const row of rows) {
    const actual = row.actual === null || row.actual === undefined ? 'no data' : row.actual;
    lines.push(`${row.ok ? 'PASS' : 'FAIL'}  ${row.name}: ${actual}   (target ${row.target})`);
  }
  const failed = rows.filter((r) => !r.ok).length;
  lines.push(failed === 0 ? 'RESULT: all acceptance targets met' : `RESULT: ${failed} acceptance target(s) NOT met`);
  lines.push('');
  return lines.join('\n');
}

export const fmt = (n, digits = 1) => (n === null || n === undefined ? null : Number(n).toFixed(digits));