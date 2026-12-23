import { AlertCircle, Loader2, Wifi, WifiOff } from 'lucide-react';

const STATUS_LABEL = {
  live: 'Connected',
  connecting: 'Connecting…',
  reconnecting: 'Reconnecting…',
  offline: 'Offline',
};

export function chipLabel(ball) {
  if (ball.wicket) return 'W';
  switch (ball.extraType) {
    case 'WIDE':
      return ball.extras > 1 ? `${ball.extras}wd` : 'Wd';
    case 'NO_BALL':
      return ball.runs > 0 ? `Nb+${ball.runs}` : 'Nb';
    case 'BYE':
      return `${ball.extras}b`;
    case 'LEG_BYE':
      return `${ball.extras}lb`;
    default:
      return ball.runs === 0 ? '•' : String(ball.runs);
  }
}

export function chipClasses(ball) {
  if (ball.wicket) return 'bg-red-500 text-white';
  if (ball.extraType === 'WIDE' || ball.extraType === 'NO_BALL') return 'bg-gold/20 text-gold';
  if (ball.extraType) return 'bg-sky-500/20 text-sky-300';
  if (ball.runs === 6) return 'bg-live text-ink-950';
  if (ball.runs === 4) return 'bg-emerald-500/30 text-emerald-300';
  return 'bg-ink-700 text-slate-200';
}

function Stat({ label, value }) {
  return (
    <div className="rounded-xl bg-ink-800/80 px-3 py-2.5">
      <p className="text-[11px] uppercase tracking-wider text-slate-400">{label}</p>
      <p className="mt-0.5 text-lg font-semibold tabular-nums">{value}</p>
    </div>
  );
}

export default function Scoreboard({ match, scoreboard, lastBall, balls, status, loading, error }) {
  const isLive = match?.status === 'LIVE';
  const connected = status === 'live';

  // The simulator alternates innings between teamA (odd innings) and teamB (even innings).
  const battingTeam = scoreboard && match ? (scoreboard.innings % 2 === 1 ? match.teamA : match.teamB) : null;

  const thisOver = lastBall
    ? balls.filter((b) => b.innings === lastBall.innings && b.over === lastBall.over)
    : [];

  return (
    <section className="card" aria-labelledby="scoreboard-title">
      <div className="mb-4 flex flex-wrap items-center justify-between gap-2">
        <div className="flex items-center gap-2">
          {isLive && (
            <span className="inline-flex items-center gap-1.5 rounded-full bg-live/15 px-2.5 py-1 text-xs font-bold text-live">
              <span className="h-2 w-2 animate-pulse rounded-full bg-live" aria-hidden="true" />
              LIVE
            </span>
          )}
          <h2 id="scoreboard-title" className="text-sm font-semibold text-slate-300">
            {match ? `${match.teamA} vs ${match.teamB}` : 'Match'}
          </h2>
        </div>

        <span
          className={`inline-flex items-center gap-1.5 text-xs ${connected ? 'text-live' : 'text-gold'}`}
          role="status"
        >
          {connected ? <Wifi size={14} aria-hidden="true" /> : <WifiOff size={14} aria-hidden="true" />}
          {STATUS_LABEL[status] ?? status}
        </span>
      </div>

      {loading && !scoreboard && (
        <p className="flex items-center gap-2 py-8 text-sm text-slate-400">
          <Loader2 className="animate-spin" size={18} aria-hidden="true" /> Loading scoreboard…
        </p>
      )}

      {error && !scoreboard && (
        <p className="flex items-center gap-2 rounded-xl bg-red-500/10 px-3 py-2 text-sm text-red-300" role="alert">
          <AlertCircle size={16} aria-hidden="true" /> {error}
        </p>
      )}

      {scoreboard && (
        <>
          <div className="flex flex-wrap items-end justify-between gap-4">
            <div>
              <p className="text-sm text-slate-400">
                {battingTeam ? `${battingTeam} batting` : 'Batting'} · Innings {scoreboard.innings}
              </p>
              <p className="text-5xl font-extrabold tabular-nums tracking-tight sm:text-6xl" aria-live="polite">
                {scoreboard.runs}
                <span className="text-3xl text-slate-400 sm:text-4xl">/{scoreboard.wickets}</span>
              </p>
            </div>
            <p className="pb-1 text-right text-sm text-slate-300">
              <span className="text-2xl font-bold tabular-nums text-white">{scoreboard.overs}</span> overs
            </p>
          </div>

          <div className="mt-4 grid grid-cols-2 gap-2 sm:grid-cols-4">
            <Stat label="Run rate" value={Number(scoreboard.runRate).toFixed(2)} />
            <Stat label="Extras" value={scoreboard.extras} />
            <Stat label="Legal balls" value={scoreboard.legalBalls} />
            <Stat label="Wickets" value={scoreboard.wickets} />
          </div>

          {lastBall && (
            <div className="mt-4 grid gap-3 border-t border-ink-700 pt-4 sm:grid-cols-2">
              <div>
                <p className="text-[11px] uppercase tracking-wider text-slate-400">Last delivery · batter</p>
                <p className="font-medium">{lastBall.batsman}</p>
              </div>
              <div>
                <p className="text-[11px] uppercase tracking-wider text-slate-400">Bowler</p>
                <p className="font-medium">{lastBall.bowler}</p>
              </div>
            </div>
          )}

          {thisOver.length > 0 && (
            <div className="mt-4">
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