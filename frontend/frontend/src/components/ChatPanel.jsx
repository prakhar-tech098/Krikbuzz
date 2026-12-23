import { useEffect, useMemo, useRef, useState } from 'react';
import { Loader2, MessageSquare, Send } from 'lucide-react';
import { chatApi, errorMessage } from '../services/api.js';
import { useAuth } from '../context/AuthContext.jsx';

const MAX_LENGTH = 500;

const formatTime = (timestamp) =>
  new Date(timestamp).toLocaleTimeString([], { hour: '2-digit', minute: '2-digit' });

export default function ChatPanel({ liveMessages }) {
  const { user } = useAuth();
  const [history, setHistory] = useState([]);
  const [loading, setLoading] = useState(true);
  const [loadError, setLoadError] = useState(null);
  const [text, setText] = useState('');
  const [sending, setSending] = useState(false);
  const [sendError, setSendError] = useState(null);
  const [cooldown, setCooldown] = useState(0);
  const listRef = useRef(null);

  useEffect(() => {
    let cancelled = false;
    chatApi
      .recent(50)
      .then(({ data }) => {
        if (!cancelled) setHistory(data.messages);
      })
      .catch((err) => {
        if (!cancelled) setLoadError(errorMessage(err, 'Could not load chat history.'));
      })
      .finally(() => {
        if (!cancelled) setLoading(false);
      });
    return () => {
      cancelled = true;
    };
  }, []);

  // History (REST) + live (WebSocket), de-duplicated by id.
  const messages = useMemo(() => {
    const byId = new Map();
    [...history, ...liveMessages].forEach((m) => byId.set(m.id, m));
    return [...byId.values()].sort((a, b) => a.id - b.id).slice(-100);
  }, [history, liveMessages]);

  useEffect(() => {
    const el = listRef.current;
    if (el) el.scrollTop = el.scrollHeight;
  }, [messages.length]);

  useEffect(() => {
    if (cooldown <= 0) return undefined;
    const timer = setTimeout(() => setCooldown((c) => c - 1), 1000);
    return () => clearTimeout(timer);
  }, [cooldown]);

  async function handleSubmit(event) {
    event.preventDefault();
    const trimmed = text.trim();
    if (!trimmed || sending || cooldown > 0) return;

    setSending(true);
    setSendError(null);
    try {
      const { data } = await chatApi.send(trimmed);
      setText('');
      setHistory((prev) => (prev.some((m) => m.id === data.id) ? prev : [...prev, data]));
    } catch (err) {
      const status = err.response?.status;
      if (status === 429) {
        const retry = Number(err.response.headers?.['retry-after']) || 10;
        setCooldown(retry);
        setSendError('You are sending messages too fast. Please wait a moment.');
      } else if (status === 422) {
        setSendError(errorMessage(err, 'That message was rejected by moderation.'));
      } else {
        setSendError(errorMessage(err, 'Could not send your message.'));
      }
    } finally {
      setSending(false);
    }
  }

  return (
    <section className="card flex flex-col" aria-labelledby="chat-title">
      <h2 id="chat-title" className="section-title">
        <MessageSquare size={16} className="text-live" aria-hidden="true" /> Fan chat
      </h2>

      <div
        ref={listRef}
        className="h-72 space-y-2 overflow-y-auto rounded-xl bg-ink-950/50 p-3"
        aria-live="polite"
        aria-label="Chat messages"
      >
        {loading && (
          <p className="flex items-center gap-2 text-sm text-slate-400">
            <Loader2 className="animate-spin" size={16} aria-hidden="true" /> Loading chat…
          </p>
        )}
        {loadError && <p className="text-sm text-red-300" role="alert">{loadError}</p>}
        {!loading && !loadError && messages.length === 0 && (
          <p className="text-sm text-slate-500">No messages yet. Say something about the match!</p>
        )}

        {messages.map((m) => {
          const mine = m.username === user?.name;
          return (
            <div key={m.id} className={`animate-slide-in max-w-[85%] ${mine ? 'ml-auto' : ''}`}>
              <div className={`rounded-2xl px-3 py-2 text-sm ${mine ? 'bg-live/15' : 'bg-ink-800'}`}>
                <p className="mb-0.5 flex items-baseline gap-2 text-xs">
                  <span className={`font-semibold ${mine ? 'text-live' : 'text-slate-300'}`}>{m.username}</span>
                  <time dateTime={m.timestamp} className="text-slate-500">{formatTime(m.timestamp)}</time>
                </p>
                <p className="break-words text-slate-100">{m.text}</p>
              </div>
            </div>
          );
        })}
      </div>

      <form onSubmit={handleSubmit} className="mt-3">
        <label htmlFor="chat-input" className="sr-only">Message</label>
        <div className="flex gap-2">
          <input
            id="chat-input"
            className="input"
            value={text}
            maxLength={MAX_LENGTH}
            onChange={(e) => setText(e.target.value)}
            placeholder="Share your thoughts…"
            autoComplete="off"
          />
          <button
            type="submit"
            className="btn-primary shrink-0"
            disabled={!text.trim() || sending || cooldown > 0}
            aria-label="Send message"
          >
            {sending ? <Loader2 className="animate-spin" size={16} aria-hidden="true" /> : <Send size={16} aria-hidden="true" />}
            {cooldown > 0 ? `${cooldown}s` : <span className="hidden sm:inline">Send</span>}
          </button>
        </div>
        <div className="mt-1.5 flex items-start justify-between gap-3 text-xs">
          <p className={sendError ? 'text-red-300' : 'text-slate-500'} role={sendError ? 'alert' : undefined}>
            {sendError || 'Be respectful. Abusive messages are blocked.'}
          </p>
          <span className="shrink-0 tabular-nums text-slate-500">{text.length}/{MAX_LENGTH}</span>
        </div>
      </form>
    </section>
  );
}