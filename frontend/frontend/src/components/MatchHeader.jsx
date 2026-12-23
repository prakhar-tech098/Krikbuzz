import { AlertCircle, Loader2, Wifi, WifiOff } from 'lucide-react';
import { chipClasses, chipLabel } from './Scoreboard.jsx';
import { fmtNumber } from '../utils/scorecard.js';

const STATUS_LABEL = {
  live: 'Connected',
  connecting: 'Connecting…',
  reconnecting: 'Reconnecting…',
  offline: 'Offline',
};

function Stat({ label, value }) {
  return (
    <div className="rounded-xl bg-ink-800/80 px-3 py-2.5">
      <p className="text-[11px] uppercase tracking-wider text-slate-400">{label}</p>
      <p className="mt-0.5 text-lg font-semibold tabular-nums">{value}</p>
    </div>
  );
}

export default function MatchHeader({ match, scorecard, status, balls, loading, error }) {
  const connected = status === 'live';
  const viewingLatest = scorecard && scorecard.innings === scorecard.latestInnings;
  const live = match?.status === 'LIVE' && viewingLatest && !scorecard.inningsComplete;

  const lastBall = balls.length > 0 ? balls[balls.length - 1] : null;
  const thisOver =
    live && lastBall && lastBall.innings === scorecard.innings
      ? balls.filter((b) => b.innings === lastBall.innings && b.over === lastBall.over)
      : [];

  return (
    <section className="card" aria-labelledby="match-title">
      <div className="mb-3 flex flex-wrap items-center justify-between gap-2">
        <div className="flex items-center gap-2">
          {live ? (
            <span className="inline-flex items-center gap-1.5 rounded-full bg-live/15 px-2.5 py-1 text-xs font-bold text-live">
              <span className="h-2 w-2 animate-pulse rounded-full bg-live" aria-hidden="true" />
              LIVE
            </span>
          ) : (
            scorecard && (
              <span className="rounded-full bg-ink-700 px-2.5 py-1 text-xs font-bold text-slate-300">
                {scorecard.inningsComplete ? 'INNINGS COMPLETE' : 'IN PROGRESS'}
              </span>
            )
          )}
          <h1 id="match-title" className="text-sm font-semibold text-slate-200">
            {match ? `${match.teamA} vs ${match.teamB}` : 'Match'}
          </h1>
        </div>

        <span className={`inline-flex items-center gap-1.5 text-xs ${connected ? 'text-live' : 'text-gold'}`} role="status">
          {connected ? <Wifi size={14} aria-hidden="true" /> : <WifiOff size={14} aria-hidden="true" />}
          {STATUS_LABEL[status] ?? status}
        </span>
      </div>

      {loading && !scorecard && (
        <p className="flex items-center gap-2 py-6 text-sm text-slate-400">
          <Loader2 className="animate-spin" size={18} aria-hidden="true" /> Loading match…
        </p>
      )}

      {error && !scorecard && (
        <p className="flex items-center gap-2 rounded-xl bg-red-500/10 px-3 py-2 text-sm text-red-300" role="alert">
          <AlertCircle size={16} aria-hidden="true" /> {error}
        </p>
      )}

      {scorecard && (
        <>
          <div className="flex flex-wrap items-end justify-between gap-4">
            <div>
              <p className="text-sm text-slate-400">
                {scorecard.battingTeam} batting · Innings {scorecard.innings}
              </p>
              <p className="text-5xl font-extrabold tabular-nums tracking-tight sm:text-6xl" aria-live="polite">
                {scorecard.totalRuns}
                <span className="text-3xl text-slate-400 sm:text-4xl">/{scorecard.wickets}</span>
              </p>
            </div>
            <p className="pb-1 text-right text-sm text-slate-300">
              <span className="text-2xl font-bold tabular-nums text-white">{scorecard.overs}</span> overs
            </p>
          </div>

          <div className="mt-4 grid grid-cols-2 gap-2 sm:grid-cols-4">
            <Stat label="Run rate" value={fmtNumber(Number(scorecard.runRate).toFixed(2))} />
            <Stat label="Extras" value={scorecard.extras} />
            <Stat label="Legal balls" value={scorecard.legalBalls} />
            <Stat label="Wickets" value={scorecard.wickets} />
          </div>

          {thisOver.length > 0 && (
            <div className="mt-4 border-t border-ink-700 pt-3">
              <p className="mb-2 text-[11px] uppercase tracking-wider text-slate-400">
                This over ({lastBall.over + 1})
              </p>
              <ul className="flex flex-wrap gap-2" aria-label="Deliveries this over">
                {thisOver.map((b) => (
                  <li
                    key={b.seq}
                    className={`animate-pop grid h-9 min-w-9 place-items-center rounded-full px-2 text-sm font-bold ${chipClasses(b)}`}
                  >
                    {chipLabel(b)}
                  </li>
                ))}
              </ul>
            </div>
          )}
        </>
      )}
    </section>
  );
}