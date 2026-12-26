import axios from 'axios';

export const API_BASE_URL = import.meta.env.VITE_API_BASE_URL || 'http://localhost:8080';
export const MATCH_ID = import.meta.env.VITE_MATCH_ID || 'demo';

const SESSION_KEY = 'krikbuzz.session';

// ---------- session storage (token + user) ----------

export function getStoredSession() {
  try {
    const raw = localStorage.getItem(SESSION_KEY);
    return raw ? JSON.parse(raw) : null;
  } catch {
    return null;
  }
}

export function storeSession(session) {
  localStorage.setItem(SESSION_KEY, JSON.stringify(session));
}

export function clearSession() {
  localStorage.removeItem(SESSION_KEY);
}

// ---------- axios instance ----------

let unauthorizedHandler = null;
export function setUnauthorizedHandler(handler) {
  unauthorizedHandler = handler;
}

const http = axios.create({ baseURL: API_BASE_URL, timeout: 20000 });

http.interceptors.request.use((config) => {
  const session = getStoredSession();
  if (session?.token) {
    config.headers.Authorization = `Bearer ${session.token}`;
  }
  return config;
});

http.interceptors.response.use(
  (response) => response,
  (error) => {
    const hadToken = Boolean(getStoredSession()?.token);
    const isAuthCall = error.config?.url?.includes('/api/auth/');
    if (error.response?.status === 401 && hadToken && !isAuthCall) {
      unauthorizedHandler?.();
    }
    return Promise.reject(error);
  },
);

/** Turns an Axios error into a user-facing message using the backend's error body. */
export function errorMessage(error, fallback = 'Something went wrong. Please try again.') {
  if (error.code === 'ECONNABORTED') return 'The request timed out. Please try again.';
  if (!error.response) return 'Cannot reach the server. Check your connection.';
  const data = error.response.data;
  if (data?.fieldErrors && Object.keys(data.fieldErrors).length > 0) {
    return Object.values(data.fieldErrors).join('. ');
  }
  return data?.message || fallback;
}

// ---------- endpoints (shapes match the backend DTOs) ----------

export const authApi = {
  login: (email, password) => http.post('/api/auth/login', { email, password }),
  signup: (name, email, password) => http.post('/api/auth/signup', { name, email, password }),
};

export const matchApi = {
  getMatch: (id = MATCH_ID) => http.get(`/api/matches/${id}`),
  getScoreboard: (id = MATCH_ID) => http.get(`/api/matches/${id}/scoreboard`),
  /** Full scorecard of one innings; omit `innings` for the latest. */
  getScorecard: (innings, id = MATCH_ID) =>
    http.get(`/api/matches/${id}/scorecard`, { params: innings ? { innings } : {} }),
  /** Most recent N balls, ascending. Avoids downloading the whole history. */
  getRecentBalls: (last = 60, id = MATCH_ID) => http.get(`/api/matches/${id}/balls`, { params: { last } }),
  getBallsSince: (since, id = MATCH_ID) => http.get(`/api/matches/${id}/balls`, { params: { since } }),
};

export const predictionApi = {
  create: (innings, over, bucket, id = MATCH_ID) =>
    http.post(`/api/matches/${id}/predictions`, { innings, over, bucket }),
  mine: (id = MATCH_ID) => http.get(`/api/matches/${id}/predictions/my`),
};

export const leaderboardApi = {
  get: (id = MATCH_ID) => http.get(`/api/matches/${id}/leaderboard`),
};

export const chatApi = {
  recent: (limit = 50, id = MATCH_ID) => http.get(`/api/matches/${id}/chat`, { params: { limit } }),
  send: (text, id = MATCH_ID) => http.post(`/api/matches/${id}/chat`, { text }),
};

export const askApi = {
  ask: (question, id = MATCH_ID) => http.post(`/api/matches/${id}/ask`, { question }),
};

export const adminApi = {
  /** Wipes the match and starts a fresh one in the given format (T20 | ODI | TEST). The simulator does the toss. */
  startMatch: (format, id = MATCH_ID) =>
    http.post(`/api/admin/matches/${id}/reset`, null, { params: { format } }),
  abandon: (noResult = false, id = MATCH_ID) =>
    http.post(`/api/admin/matches/${id}/abandon`, null, { params: { noResult } }),
  simulator: () => http.get('/api/admin/simulator'),
  setSpeed: (mode) => http.post('/api/admin/simulator/speed', null, { params: { mode } }),
};

export const pushApi = {
  getPublicKey: () => http.get('/api/push/vapid-public-key'),
  subscribe: (subscription, id = MATCH_ID) =>
    http.post('/api/push/subscribe', {
      matchId: id,
      endpoint: subscription.endpoint,
      keys: subscription.keys,
    }),
  unsubscribe: (endpoint, id = MATCH_ID) =>
    http.delete('/api/push/subscribe', { params: { endpoint, matchId: id } }),
};