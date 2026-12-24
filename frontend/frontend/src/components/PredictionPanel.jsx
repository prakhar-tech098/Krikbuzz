import { useCallback, useEffect, useRef, useState } from 'react';
import { CheckCircle2, Loader2, Lock, Target } from 'lucide-react';
import { errorMessage, predictionApi } from '../services/api.js';

const BUCKETS = ['0-5', '6-10', '11+'];
const FINISHED = ['COMPLETED', 'ABANDONED', 'NO_RESULT'];

/** The next over whose first delivery has not been bowled yet, or why predictions are closed. */
function openTarget(match, lastBall) {
  if (!match) return null;
  if (FINISHED.includes(match.status)) return { closed: 'The match is over. Predictions are closed.' };

  let innings;
  let over = 0;
  if (match.status === 'UPCOMING') {
    innings = 1;
  } else if (match.status === 'INNINGS_BREAK') {
    innings = (match.currentInnings ?? 0) + 1;
  } else {
    innings = match.currentInnings;
    over = lastBall && lastBall.innings === innings ? lastBall.over + 1 : 0;
  }

  if (match.inningsLimit != null && innings > match.inningsLimit) {
    return { closed: 'No more innings to predict.' };
  }
  if (match.oversPerInnings != null && over >= match.oversPerInnings) {
    return { closed: 'No more overs to predict in this innings.' };
  }
  return { innings, over };
}

const overLabel = (over) => `Over ${over + 1}`;

export default function PredictionPanel({ match, lastBall, overTick }) {
  const [predictions, setPredictions] = useState([]);
  const [loading, setLoading] = useState(true);
  const [loadError, setLoadError] = useState(null);
  const [selected, setSelected] = useState(null);
  const [submitting, setSubmitting] = useState(false);
  const [feedback, setFeedback] = useState(null); // { type: 'ok' | 'error', text }
  const refreshTimer = useRef(null);

  const load = useCallback(async () => {
    try {
      const { data } = await predictionApi.mine();
      setPredictions(data.predictions);
      setLoadError(null);
    } catch (err) {
      setLoadError(errorMessage(err, 'Could not load your predictions.'));
    } finally {
      setLoading(false);
    }
  }, []);

  useEffect(() => {
    load();
  }, [load]);

  // Over finished -> the backend scores predictions right after; refresh shortly after.
  useEffect(() => {
    if (overTick === 0) return undefined;
    refreshTimer.current = setTimeout(load, 1500);
    return () => clearTimeout(refreshTimer.current);
  }, [overTick, load]);

  const target = openTarget(match, lastBall);
  const closedReason = target?.closed;
  const targetInnings = target?.innings;
  const targetOver = target?.over;
  const existing =
    targetInnings != null
      ? predictions.find((p) => p.innings === targetInnings && p.over === targetOver)
      : null;

  const inProgress =
    match?.status === 'LIVE' && lastBall
      ? predictions.find((p) => p.innings === lastBall.innings && p.over === lastBall.over && p.status === 'PENDING')
      : null;

  // Drop a stale selection when the open over changes.
  useEffect(() => {
    setSelected(null);
    setFeedback(null);
  }, [targetInnings, targetOver]);

  async function submit() {
    if (!selected || targetInnings == null) return;
    setSubmitting(true);
    setFeedback(null);
    try {
      await predictionApi.create(targetInnings, targetOver, selected);
      setFeedback({ type: 'ok', text: `Prediction locked in for ${overLabel(targetOver)}.` });
      await load();
    } catch (err) {
      setFeedback({ type: 'error', text: errorMessage(err, 'Could not submit your prediction.') });
      load(); // the over may have just started
    } finally {
      setSubmitting(false);
    }
  }

  return (
    <section className="card" aria-labelledby="predict-title">
      <h2 id="predict-title" className="section-title">
        <Target size={16} className="text-live" aria-hidden="true" /> Predict the over
      </h2>

      {inProgress && (
        <p className="mb-3 flex items-center gap-2 rounded-xl bg-ink-800 px-3 py-2 text-xs text-slate-300">
          <Lock size={14} className="text-gold" aria-hidden="true" />
          {overLabel(lastBall.over)} is in progress: your pick <b className="text-white">{inProgress.bucket}</b> is locked.
        </p>
      )}

      {!match ? (
        <p className="flex items-center gap-2 text-sm text-slate-400">
          <Loader2 className="animate-spin" size={16} aria-hidden="true" /> Loading match…
        </p>
      ) : closedReason ? (
        <p className="text-sm text-slate-400">{closedReason}</p>
      ) : existing ? (
        <div className="rounded-xl border border-live/30 bg-live/10 p-3 text-sm">
          <p className="flex items-center gap-2 font-medium text-live">
            <CheckCircle2 size={16} aria-hidden="true" /> Submitted for {overLabel(existing.over)}
          </p>
          <p className="mt-1 text-slate-300">
            Your pick: <b className="text-white">{existing.bucket}</b> runs. It locks when the over starts.
          </p>
        </div>
      ) : (
        <>
          <p className="mb-3 text-sm text-slate-300">
            How many runs (including extras) in <b className="text-white">{overLabel(targetOver)}</b> of innings{' '}
            {targetInnings}?
          </p>

          <div role="radiogroup" aria-label="Runs bucket" className="grid grid-cols-3 gap-2">
            {BUCKETS.map((bucket) => (
              <button
                key={bucket}
                type="button"
                role="radio"
                aria-checked={selected === bucket}
                onClick={() => setSelected(bucket)}
                className={`rounded-xl border px-3 py-3 text-base font-bold transition focus-visible:outline-2 focus-visible:outline-live ${
                  selected === bucket
                    ? 'border-live bg-live/15 text-live'
                    : 'border-ink-600 bg-ink-800 text-slate-200 hover:border-slate-400'
                }`}
              >
                {bucket}
              </button>
            ))}
          </div>

          <button type="button" className="btn-primary mt-3 w-full" disabled={!selected || submitting} onClick={submit}>
            {submitting ? <Loader2 className="animate-spin" size={16} aria-hidden="true" /> : <Target size={16} aria-hidden="true" />}
            Lock in prediction
          </button>
          <p className="mt-2 text-xs text-slate-500">Correct bucket: 10 pts · adjacent bucket: 3 pts.</p>
        </>
      )}

      {feedback && (
        <p
          role={feedback.type === 'error' ? 'alert' : 'status'}
          className={`mt-3 rounded-xl px-3 py-2 text-sm ${
            feedback.type === 'error' ? 'bg-red-500/10 text-red-300' : 'bg-live/10 text-live'
          }`}
        >
          {feedback.text}
        </p>
      )}

      <h3 className="mb-2 mt-5 text-xs font-semibold uppercase tracking-wider text-slate-400">Your predictions</h3>

      {loading && (
        <p className="flex items-center gap-2 text-sm text-slate-400">
          <Loader2 className="animate-spin" size={16} aria-hidden="true" /> Loading…
        </p>
      )}
      {loadError && <p className="text-sm text-red-300" role="alert">{loadError}</p>}
      {!loading && !loadError && predictions.length === 0 && (
        <p className="text-sm text-slate-500">No predictions yet. Pick a bucket above.</p>
      )}

      {predictions.length > 0 && (
        <div className="overflow-x-auto">
          <table className="w-full text-left text-sm">
            <thead className="text-xs uppercase tracking-wider text-slate-500">
              <tr>
                <th className="py-1 pr-3 font-medium">Inn.</th>
                <th className="py-1 pr-3 font-medium">Over</th>
                <th className="py-1 pr-3 font-medium">Pick</th>
                <th className="py-1 pr-3 font-medium">Status</th>
                <th className="py-1 text-right font-medium">Pts</th>
              </tr>
            </thead>
            <tbody>
              {[...predictions].reverse().slice(0, 15).map((p) => (
                <tr key={p.id} className="border-t border-ink-700">
                  <td className="py-1.5 pr-3 tabular-nums">{p.innings}</td>
                  <td className="py-1.5 pr-3 tabular-nums">{p.over + 1}</td>
                  <td className="py-1.5 pr-3 font-medium">{p.bucket}</td>
                  <td className="py-1.5 pr-3">
                    <span
                      className={`rounded-full px-2 py-0.5 text-xs font-semibold ${
                        p.status === 'SCORED' ? 'bg-live/15 text-live' : 'bg-gold/15 text-gold'
                      }`}
                    >
                      {p.status === 'SCORED' ? 'Scored' : 'Pending'}
                    </span>
                  </td>
                  <td className="py-1.5 text-right font-semibold tabular-nums">{p.status === 'SCORED' ? p.points : '–'}</td>
                </tr>
              ))}
            </tbody>
          </table>
        </div>
      )}
    </section>
  );
}