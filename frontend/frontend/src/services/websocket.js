const DEFAULT_WS_BASE = (import.meta.env.VITE_API_BASE_URL || 'http://localhost:8080').replace(/^http/, 'ws');
export const WS_BASE_URL = import.meta.env.VITE_WS_BASE_URL || DEFAULT_WS_BASE;

/**
 * Native WebSocket with automatic reconnect (exponential backoff + jitter).
 * `getSince` is called on every (re)connect, so the server replays exactly the balls we missed.
 */
export class MatchSocket {
  constructor({ matchId, getSince, onStatus, onMessage }) {
    this.matchId = matchId;
    this.getSince = getSince;
    this.onStatus = onStatus;
    this.onMessage = onMessage;
    this.ws = null;
    this.attempt = 0;
    this.timer = null;
    this.closedByUser = false;
  }

  connect() {
    this.closedByUser = false;
    this.onStatus(this.attempt === 0 ? 'connecting' : 'reconnecting');

    const url = `${WS_BASE_URL}/ws?matchId=${encodeURIComponent(this.matchId)}&since=${this.getSince()}`;
    const ws = new WebSocket(url);
    this.ws = ws;

    ws.onopen = () => {
      this.attempt = 0;
      this.onStatus('live');
    };

    ws.onmessage = (event) => {
      try {
        this.onMessage(JSON.parse(event.data));
      } catch {
        // ignore malformed frames
      }
    };

    ws.onclose = () => {
      if (this.ws !== ws || this.closedByUser) return;
      this.scheduleReconnect();
    };

    ws.onerror = () => {
      // onclose follows and handles the retry
    };
  }

  scheduleReconnect() {
    this.onStatus('reconnecting');
    const delay = Math.min(15000, 1000 * 2 ** this.attempt) + Math.random() * 500;
    this.attempt += 1;
    this.timer = setTimeout(() => this.connect(), delay);
  }

  close() {
    this.closedByUser = true;
    clearTimeout(this.timer);
    if (this.ws) {
      this.ws.onclose = null;
      this.ws.close();
      this.ws = null;
    }
  }
}