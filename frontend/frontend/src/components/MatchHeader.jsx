import { AlertCircle, Coffee, Loader2, Wifi, WifiOff } from 'lucide-react';
import ResultBanner from './ResultBanner.jsx';
import { chipClasses, chipLabel } from './Scoreboard.jsx';
import { fmtNumber, ordinal, teamCode } from '../utils/scorecard.js';
import WicketAlertButton from './WicketAlertButton.jsx';

const CONNECTION_LABEL = {
  live: 'Connected',
  connecting: 'Connecting…',
  reconnecting: 'Reconnecting…',
  offline: 'Offline',
};

const FORMAT_LABEL = { T20: 'T20', ODI: 'ODI', TEST: 'Test' };

function TeamBadge({ name, active, reverse }) {
  return (
    <div className={`flex items-center gap-2.5 ${reverse ? 'flex-row-reverse text-right' : ''}`}>
      <span
        aria-hidden="true"
        className={`grid h-11 w-11 shrink-0 place-items-center rounded-full border text-sm font-extrabold tracking-wide ${
          active ? 'border-live bg-live/15 text-live' : 'border-ink-600 bg-ink-800 text-slate-200'
        }`}
      >
        {teamCode(name)}
      </span>
      <span className="font-semibold">{name}</span>
    </div>
  );
}

function StatusChip({ status }) {
  switch (status) {
    case 'LIVE':
      return (
        <span className="inline-flex items-center gap-1.5 rounded-full bg-live/15 px-2.5 py-1 text-xs font-bold text-live">
          <span className="h-2 w-2 animate-pulse rounded-full bg-live" aria-hidden="true" />
          LIVE
        </span>
      );
    case 'INNINGS_BREAK':
      return <span className="rounded-full bg-gold/15 px-2.5 py-1 text-xs font-bold text-gold">INNINGS BREAK</span>;
    case 'COMPLETED':
      return <span className="rounded-full bg-ink-700 px-2.5 py-1 text-xs font-bold text-slate-200">COMPLETED</span>;
    case 'ABANDONED':
    case 'NO_RESULT':
      return <span className="rounded-full bg-ink-700 px-2.5 py-1 text-xs font-bold text-slate-200">{status.replace('_', ' ')}</span>;
    case 'UPCOMING':
      return <span className="rounded-full bg-sky-500/15 px-2.5 py-1 text-xs font-bold text-sky-300">UPCOMING</span>;
    default:
      return null;
  }
}

function Tile({ label, value, highlight }) {
  return (
    <div className={`rounded-xl px-3 py-2.5 ${highlight ? 'bg-live/10' : 'bg-ink-800/80'}`}>
      <p className="text-[11px] uppercase tracking-wider text-slate-400">{label}</p>
      <p className={`mt-0.5 text-lg font-semibold tabular-nums ${highlight ? 'text-live' : ''}`}>{value}</p>
    </div>
  );
}

export default function MatchHeader({ match, scorecard, status, balls, loading, error }) {
  const connected = status === 'live';
  const inningsList = scorecard?.inningsList ?? [];
  const current = inningsList.length > 0 ? inningsList[inningsList.length - 1] : null;
  const matchStatus = match?.status;

  const isLive = matchStatus === 'LIVE';
  const isBreak = matchStatus === 'INNINGS_BREAK';
  const isUpcoming = matchStatus === 'UPCOMING';
  const isFinished = ['COMPLETED', 'ABANDONED', 'NO_RESULT'].includes(matchStatus);

  const battingTeam = isLive && scorecard?.innings > 0 ? scorecard.battingTeam : null;

  // Chase statistics only exist in the final innings of the match.
  const chasing = isLive && match.target != null && current && current.innings === match.inningsLimit;
  const runsRequired = chasing ? Math.max(0, match.target - current.runs) : null;
  const ballsRemaining = chasing && match.oversPerInnings ? match.oversPerInnings * 6 - current.legalBalls : null;
  const requiredRate = chasing && ballsRemaining > 0 ? (runsRequired * 6) / ballsRemaining : null;

  const lastBall = balls.length > 0 ? balls[balls.length - 1] : null;
  const thisOver =
    isLive && scorecard && lastBall && lastBall.innings === scorecard.innings
      ? balls.filter((b) => b.innings === lastBall.innings && b.over === lastBall.over)
      : [];

  const nextTeam =
    isBreak && current && match.inningsLimit === 2
      ? (current.battingTeam === match.teamA ? match.teamB : match.teamA)
      : null;

  return (
    <section className="card" aria-labelledby="match-title">
      <div className="mb-4 flex flex-wrap items-center justify-between gap-2">
        <div className="flex flex-wrap items-center gap-2">
          <StatusChip status={matchStatus} />
          {match?.format && (
            <span className="rounded-full bg-ink-700 px-2.5 py-1 text-xs font-bold text-slate-200">
              {FORMAT_LABEL[match.format] ?? match.format}
            </span>
          )}
        </div>
        <div className="flex items-center gap-2.5">
          <WicketAlertButton matchId={match?.id} />
          <span className={`inline-flex items-center gap-1.5 text-xs ${connected ? 'text-live' : 'text-gold'}`} role="status">
            {connected ? <Wifi size={14} aria-hidden="true" /> : <WifiOff size={14} aria-hidden="true" />}
            {CONNECTION_LABEL[status] ?? status}
          </span>
        </div>
      </div>

      {match && (
        <div className="flex items-center justify-between gap-3">
          <TeamBadge name={match.teamA} active={battingTeam === match.teamA} />
          <span className="text-xs font-bold tracking-widest text-slate-500">VS</span>
          <TeamBadge name={match.teamB} active={battingTeam === match.teamB} reverse />
        </div>
      )}
      <h1 id="match-title" className="sr-only">
        {match ? `${match.teamA} vs ${match.teamB}` : 'Match'}
      </h1>

      {match?.tossWinner && (
        <p className="mt-3 text-center text-xs text-slate-400">
          {match.tossWinner} won the toss and chose to {match.tossDecision === 'BAT' ? 'bat' : 'bowl'} first
        </p>
      )}

      {(loading && !scorecard) && (
        <p className="flex items-center gap-2 py-6 text-sm text-slate-400">
          <Loader2 className="animate-spin" size={18} aria-hidden="true" /> Loading match…
        </p>
      )}

      {error && !scorecard && (
        <p className="mt-3 flex items-center gap-2 rounded-xl bg-red-500/10 px-3 py-2 text-sm text-red-300" role="alert">
          <AlertCircle size={16} aria-hidden="true" /> {error}
        </p>
      )}

      {isUpcoming && (
        <p className="py-6 text-center text-sm text-slate-300">The match has not started yet. Waiting for the toss…</p>
      )}

      {isFinished && match && <ResultBanner match={match} inningsList={inningsList} />}

      {isBreak && current && (
        <div className="mt-4 rounded-xl border border-gold/30 bg-gold/10 p-4 text-center" role="status">
          <p className="flex items-center justify-center gap-2 text-xs font-bold uppercase tracking-widest text-gold">
            <Coffee size={14} aria-hidden="true" /> Innings break
          </p>
          <p className="mt-2 text-sm text-slate-300">
            {current.battingTeam}{' '}
            <b className="text-xl text-white tabular-nums">
              {current.runs}/{current.wickets}
            </b>{' '}
            <span className="text-xs text-slate-400">({current.overs} ov)</span>
          </p>
          {match.target != null && (
            <p className="mt-1 text-sm text-slate-300">
              {nextTeam ? `${nextTeam} need` : 'Target'}{' '}
              <b className="text-live tabular-nums">{match.target}</b> to win
              {match.oversPerInnings ? ` from ${match.oversPerInnings} overs` : ''}
            </p>
          )}
          {nextTeam && <p className="mt-1 text-xs text-slate-400">{nextTeam} will bat next</p>}
        </div>
      )}

      {isLive && scorecard && scorecard.innings > 0 && (
        <>
          <div className="mt-4 flex flex-wrap items-end justify-between gap-4">
            <div>
              <p className="text-sm text-slate-400">
                {scorecard.battingTeam} batting · {ordinal(scorecard.innings)} innings
              </p>
              <p className="text-5xl font-extrabold tabular-nums tracking-tight sm:text-6xl" aria-live="polite">
                {scorecard.totalRuns}
                <span className="text-3xl text-slate-400 sm:text-4xl">/{scorecard.wickets}</span>
              </p>
            </div>
            <p className="pb-1 text-right text-sm text-slate-300">
              <span className="text-2xl font-bold tabular-nums text-white">{scorecard.overs}</span>
              {match.oversPerInnings ? ` / ${match.oversPerInnings}` : ''} overs
            </p>
          </div>

          {chasing && (
            <p className="mt-2 text-sm font-medium text-live" aria-live="polite">
              {scorecard.battingTeam} need {runsRequired} run{runsRequired === 1 ? '' : 's'}
              {ballsRemaining != null ? ` from ${ballsRemaining} ball${ballsRemaining === 1 ? '' : 's'}` : ''}
            </p>
          )}

          {chasing ? (
            <div className="mt-4 grid grid-cols-2 gap-2 sm:grid-cols-5">
              <Tile label="Target" value={match.target} />
              <Tile label="Need" value={runsRequired} highlight />
              <Tile label="Balls left" value={ballsRemaining ?? '–'} />
              <Tile label="Current RR" value={fmtNumber(Number(scorecard.runRate).toFixed(2))} />
              <Tile label="Required RR" value={requiredRate != null ? requiredRate.toFixed(2) : '–'} highlight />
            </div>
          ) : (
            <div className="mt-4 grid grid-cols-2 gap-2 sm:grid-cols-4">
              <Tile label="Run rate" value={fmtNumber(Number(scorecard.runRate).toFixed(2))} />
              <Tile label="Extras" value={scorecard.extras} />
              <Tile label="Legal balls" value={scorecard.legalBalls} />
              <Tile
                label={match.oversPerInnings ? 'Overs left' : 'Wickets'}
                value={
                  match.oversPerInnings
                    ? fmtOversLeft(match.oversPerInnings * 6 - scorecard.legalBalls)
                    : scorecard.wickets
                }
              />
            </div>
          )}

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

function fmtOversLeft(ballsLeft) {
  const left = Math.max(0, ballsLeft);
  return `${Math.floor(left / 6)}.${left % 6}`;
}