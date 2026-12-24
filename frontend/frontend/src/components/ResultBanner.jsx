import { Trophy } from 'lucide-react';

const HEADING = {
  COMPLETED: 'Match completed',
  ABANDONED: 'Match abandoned',
  NO_RESULT: 'No result',
};

const scoreText = (entries) =>
  entries.map((e) => `${e.runs}/${e.wickets}${e.declared ? 'd' : ''}`).join(' & ');

export default function ResultBanner({ match, inningsList }) {
  const decisive = Boolean(match.winner);
  const teams = [match.teamA, match.teamB];

  return (
    <div
      className={`mt-4 rounded-xl border p-4 text-center ${
        decisive ? 'border-live/40 bg-live/10' : 'border-gold/40 bg-gold/10'
      }`}
      role="status"
    >
      <p className="mb-1 flex items-center justify-center gap-2 text-xs font-bold uppercase tracking-widest text-slate-300">
        <Trophy size={14} className={decisive ? 'text-live' : 'text-gold'} aria-hidden="true" />
        {HEADING[match.status] ?? 'Match completed'}
      </p>

      <p className={`text-xl font-extrabold uppercase tracking-tight sm:text-2xl ${decisive ? 'text-live' : 'text-gold'}`}>
        {match.result}
      </p>

      {inningsList.length > 0 && (
        <dl className="mt-3 grid gap-2 text-sm sm:grid-cols-2">
          {teams.map((team) => {
            const entries = inningsList.filter((i) => i.battingTeam === team);
            if (entries.length === 0) return null;
            return (
              <div key={team} className="rounded-lg bg-ink-900/70 px-3 py-2">
                <dt className={`text-xs font-semibold uppercase tracking-wider ${match.winner === team ? 'text-live' : 'text-slate-400'}`}>
                  {team}
                </dt>
                <dd className="font-bold tabular-nums">
                  {scoreText(entries)}{' '}
                  <span className="text-xs font-normal text-slate-400">
                    ({entries.map((e) => e.overs).join(' & ')} ov)
                  </span>
                </dd>
              </div>
            );
          })}
        </dl>
      )}

      {match.playerOfTheMatch && (
        <p className="mt-3 text-sm text-slate-300">
          Player of the match: <b className="text-white">{match.playerOfTheMatch}</b>
        </p>
      )}
    </div>
  );
}