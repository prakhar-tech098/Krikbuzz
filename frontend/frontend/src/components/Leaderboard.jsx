import { useCallback, useEffect, useRef, useState } from 'react';
import { Loader2, Trophy } from 'lucide-react';
import { useAuth } from '../context/AuthContext.jsx';
import { errorMessage, leaderboardApi } from '../services/api.js';

const POLL_MS = 30000;

export default function Leaderboard({ overTick }) {
  const { user } = useAuth();
  const [rows, setRows] = useState([]);
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState(null);
  const refreshTimer = useRef(null);

  const load = useCallback(async () => {
    try {
      const { data } = await leaderboardApi.get();
      setRows(data.leaderboard);
      setError(null);
    } catch (err) {
      setError(errorMessage(err, 'Could not load the leaderboard.'));
    } finally {
      setLoading(false);
    }
  }, []);

  useEffect(() => {
    load();
    const interval = setInterval(load, POLL_MS);
    return () => clearInterval(interval);
  }, [load]);

  // Predictions are scored right after an over completes.
  useEffect(() => {
    if (overTick === 0) return undefined;
    refreshTimer.current = setTimeout(load, 1500);
    return () => clearTimeout(refreshTimer.current);
  }, [overTick, load]);

  return (
    <section className="card" aria-labelledby="leaderboard-title">
      <h2 id="leaderboard-title" className="section-title">
        <Trophy size={16} className="text-gold" aria-hidden="true" /> Leaderboard
      </h2>

      {loading && (
        <p className="flex items-center gap-2 text-sm text-slate-400">
          <Loader2 className="animate-spin" size={16} aria-hidden="true" /> Loading…
        </p>
      )}
      {error && <p className="text-sm text-red-300" role="alert">{error}</p>}
      {!loading && !error && rows.length === 0 && (
        <p className="text-sm text-slate-500">No predictions yet. Be the first on the board.</p>
      )}

      {rows.length > 0 && (
        <div className="overflow-x-auto">
          <table className="w-full text-left text-sm">
            <caption className="sr-only">Prediction leaderboard</caption>
            <thead className="text-xs uppercase tracking-wider text-slate-500">
              <tr>
                <th scope="col" className="py-1 pr-3 font-medium">#</th>
                <th scope="col" className="py-1 pr-3 font-medium">Fan</th>
                <th scope="col" className="py-1 pr-3 text-right font-medium">Points</th>
                <th scope="col" className="py-1 text-right font-medium">Correct</th>
              </tr>
            </thead>
            <tbody>
              {rows.map((row) => {
                const isMe = row.userId === user?.id;
                return (
                  <tr key={row.userId} className={`border-t border-ink-700 ${isMe ? 'bg-live/10' : ''}`}>
                    <td className={`py-2 pr-3 font-bold tabular-nums ${row.rank === 1 ? 'text-gold' : ''}`}>{row.rank}</td>
                    <td className="max-w-[10rem] truncate py-2 pr-3 font-medium">
                      {row.name}
                      {isMe && <span className="ml-1.5 text-xs text-live">(you)</span>}
                    </td>
                    <td className="py-2 pr-3 text-right font-semibold tabular-nums">{row.points}</td>
                    <td className="py-2 text-right tabular-nums text-slate-300">{row.correctPredictions}</td>
                  </tr>
                );
              })}
            </tbody>
          </table>
        </div>
      )}
    </section>
  );
}