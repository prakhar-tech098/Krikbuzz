import { Loader2, Sparkles } from 'lucide-react';
import { chipClasses, chipLabel } from './Scoreboard.jsx';

const FEED_SIZE = 40;

export default function BallFeed({ balls, loading, error }) {
  const feed = [...balls].reverse().slice(0, FEED_SIZE);
  const recent = feed.slice(0, 12);

  return (
    <section className="card" aria-labelledby="feed-title">
      <h2 id="feed-title" className="section-title">
        <Sparkles size={16} className="text-live" aria-hidden="true" /> Live commentary
      </h2>

      {loading && balls.length === 0 && (
        <p className="flex items-center gap-2 py-6 text-sm text-slate-400">
          <Loader2 className="animate-spin" size={18} aria-hidden="true" /> Loading deliveries…
        </p>
      )}

      {error && balls.length === 0 && (
        <p className="rounded-xl bg-red-500/10 px-3 py-2 text-sm text-red-300" role="alert">
          {error}
        </p>
      )}

      {!loading && !error && balls.length === 0 && (
        <p className="py-6 text-sm text-slate-400">Waiting for the first delivery…</p>
      )}

      {recent.length > 0 && (
        <div className="mb-4">
          <p className="mb-2 text-[11px] uppercase tracking-wider text-slate-400">Recent deliveries</p>
          <ul className="flex flex-wrap gap-2" aria-label="Recent deliveries, newest first">
            {recent.map((b) => (
              <li
                key={b.seq}
                title={`${b.over}.${b.ball}`}
                className={`grid h-9 min-w-9 place-items-center rounded-full px-2 text-sm font-bold ${chipClasses(b)}`}
              >
                {chipLabel(b)}
              </li>
            ))}
          </ul>
        </div>
      )}

      <ol className="max-h-[28rem] space-y-2 overflow-y-auto pr-1" aria-live="polite">
        {feed.map((b) => (
          <li
            key={b.seq}
            className={`animate-slide-in flex gap-3 rounded-xl border px-3 py-2.5 ${
              b.wicket ? 'border-red-500/40 bg-red-500/10' : 'border-ink-700 bg-ink-800/60'
            }`}
          >
            <div className="flex w-12 shrink-0 flex-col items-center gap-1">
              <span className="text-xs font-semibold tabular-nums text-slate-400">
                {b.over}.{b.ball}
              </span>
              <span className={`grid h-8 min-w-8 place-items-center rounded-full px-1.5 text-sm font-bold ${chipClasses(b)}`}>
                {chipLabel(b)}
              </span>
            </div>
            <div className="min-w-0">
              <p className="text-sm text-slate-100">{b.aiCommentary || b.commentary}</p>
              <p className="mt-0.5 truncate text-xs text-slate-500">
                {b.bowler} to {b.batsman}
                {b.aiCommentary && <span className="ml-1.5 text-live/80">· AI</span>}
              </p>
            </div>
          </li>
        ))}
      </ol>
    </section>
  );
}