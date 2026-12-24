import { useCallback, useEffect, useRef, useState } from 'react';
import { Link } from 'react-router-dom';
import { AlertCircle, CheckCircle2, Gauge, Loader2, Play, RotateCcw, ShieldCheck, Square } from 'lucide-react';
import Navbar from '../components/Navbar.jsx';
import { adminApi, errorMessage, matchApi } from '../services/api.js';
import { ordinal } from '../utils/scorecard.js';

const FORMATS = [
  { id: 'T20', title: 'T20', detail: '20 overs a side · 2 innings' },
  { id: 'ODI', title: 'One Day (ODI)', detail: '50 overs a side · 2 innings' },
  { id: 'TEST', title: 'Test', detail: '4 innings · follow-on, declarations, draws' },
];

const SPEEDS = [
  { id: 'NORMAL', label: 'Normal', detail: '1×' },
  { id: 'FAST', label: 'Fast', detail: '5×' },
  { id: 'TURBO', label: 'Turbo', detail: '20×' },
];

const ACTIONS = {
  start: { title: 'Start a new match', warning: 'This deletes the current match, its predictions and the leaderboard.' },
  reset: { title: 'Reset the simulation', warning: 'This deletes the current match, its predictions and the leaderboard, and restarts it in the same format.' },
  abandon: { title: 'Abandon the match', warning: 'The match ends with status ABANDONED.' },
  noResult: { title: 'Mark as no result', warning: 'The match ends with status NO RESULT.' },
};

function Badge({ children, tone = 'slate' }) {
  const tones = {
    slate: 'bg-ink-700 text-slate-200',
    green: 'bg-live/15 text-live',
    gold: 'bg-gold/15 text-gold',
    sky: 'bg-sky-500/15 text-sky-300',
  };
  return <span className={`rounded-full px-2.5 py-1 text-xs font-bold ${tones[tone]}`}>{children}</span>;
}

const statusTone = { LIVE: 'green', INNINGS_BREAK: 'gold', UPCOMING: 'sky' };

export default function AdminDashboard() {
  const [match, setMatch] = useState(null);
  const [scorecard, setScorecard] = useState(null);
  const [simulator, setSimulator] = useState(null);
  const [format, setFormat] = useState('T20');
  const [speed, setSpeed] = useState('NORMAL');
  const [confirm, setConfirm] = useState(null); // null | 'start' | 'reset' | 'abandon' | 'noResult'
  const [busy, setBusy] = useState(false);
  const [message, setMessage] = useState(null); // { type: 'ok' | 'error', text }
  const [loadError, setLoadError] = useState(null);
  const initialised = useRef(false);

  const refresh = useCallback(async () => {
    const [m, s, sim] = await Promise.allSettled([
      matchApi.getMatch(),
      matchApi.getScorecard(),
      adminApi.simulator(),
    ]);
    if (m.status === 'fulfilled') setMatch(m.value.data);
    if (s.status === 'fulfilled') setScorecard(s.value.data);
    if (sim.status === 'fulfilled') setSimulator(sim.value.data);

    const failure = [m, s, sim].find((r) => r.status === 'rejected');
    setLoadError(failure ? errorMessage(failure.reason, 'Could not load the match status.') : null);

    if (!initialised.current && m.status === 'fulfilled' && sim.status === 'fulfilled') {
      initialised.current = true;
      setFormat(m.value.data.format ?? 'T20');
      setSpeed(sim.value.data.speed ?? 'NORMAL');
    }
  }, []);

  useEffect(() => {
    refresh();
    const interval = setInterval(refresh, 3000);
    return () => clearInterval(interval);
  }, [refresh]);

  async function changeSpeed(mode) {
    setSpeed(mode);
    try {
      await adminApi.setSpeed(mode);
      setMessage({ type: 'ok', text: `Simulator speed set to ${mode.toLowerCase()}.` });
    } catch (err) {
      setMessage({ type: 'error', text: errorMessage(err, 'Could not change the speed.') });
    }
  }

  async function run(action) {
    setBusy(true);
    setMessage(null);
    try {
      if (action === 'start' || action === 'reset') {
        const chosen = action === 'start' ? format : match?.format ?? 'T20';
        await adminApi.startMatch(chosen);
        await adminApi.setSpeed(speed);
        setMessage({ type: 'ok', text: `New ${chosen} match created. The toss happens in a moment.` });
      } else {
        await adminApi.abandon(action === 'noResult');
        setMessage({ type: 'ok', text: action === 'noResult' ? 'Match marked as no result.' : 'Match abandoned.' });
      }
      setConfirm(null);
      await refresh();
    } catch (err) {
      setMessage({ type: 'error', text: errorMessage(err, 'The action failed.') });
    } finally {
      setBusy(false);
    }
  }

  const finished = ['COMPLETED', 'ABANDONED', 'NO_RESULT'].includes(match?.status);
  const inningsNumber = scorecard?.innings ?? 0;

  return (
    <div className="min-h-screen pb-10">
      <Navbar />

      <main className="mx-auto max-w-4xl space-y-4 px-4 py-5">
        <header className="flex flex-wrap items-center justify-between gap-3">
          <div>
            <h1 className="flex items-center gap-2 text-xl font-bold">
              <ShieldCheck size={22} className="text-live" aria-hidden="true" /> Admin control panel
            </h1>
            <p className="text-sm text-slate-400">Start and control the simulated match.</p>
          </div>
          <Link to="/" className="rounded-xl border border-ink-600 px-3 py-2 text-sm text-slate-200 hover:bg-ink-800 focus-visible:outline-2 focus-visible:outline-live">
            View live scorecard
          </Link>
        </header>

        {loadError && (
          <p className="flex items-center gap-2 rounded-xl bg-red-500/10 px-3 py-2 text-sm text-red-300" role="alert">
            <AlertCircle size={16} aria-hidden="true" /> {loadError}
          </p>
        )}

        {/* ---------- current match ---------- */}
        <section className="card" aria-labelledby="status-title">
          <h2 id="status-title" className="section-title">Current match</h2>
          {!match ? (
            <p className="flex items-center gap-2 text-sm text-slate-400">
              <Loader2 className="animate-spin" size={16} aria-hidden="true" /> Loading…
            </p>
          ) : (
            <>
              <div className="flex flex-wrap items-center gap-2">
                <Badge tone={statusTone[match.status] ?? 'slate'}>{match.status.replace('_', ' ')}</Badge>
                <Badge>{match.format ?? 'T20'}</Badge>
                <Badge tone={simulator?.running ? 'green' : 'slate'}>
                  Simulator {simulator ? (simulator.running ? 'running' : 'stopped') : '…'}
                </Badge>
              </div>

              <p className="mt-3 text-lg font-semibold">
                {match.teamA} vs {match.teamB}
              </p>

              {match.tossWinner && (
                <p className="text-sm text-slate-400">
                  {match.tossWinner} won the toss and chose to {match.tossDecision === 'BAT' ? 'bat' : 'bowl'}.
                </p>
              )}

              {scorecard && inningsNumber > 0 && (
                <p className="mt-2 text-sm text-slate-300">
                  {ordinal(inningsNumber)} innings · {scorecard.battingTeam}{' '}
                  <b className="text-white tabular-nums">
                    {scorecard.totalRuns}/{scorecard.wickets}
                  </b>{' '}
                  ({scorecard.overs} ov)
                  {match.target != null && <span className="text-slate-400"> · target {match.target}</span>}
                </p>
              )}

              {finished && (
                <p className="mt-3 rounded-xl bg-live/10 px-3 py-2 text-sm font-semibold text-live" role="status">
                  {match.result}
                  {match.playerOfTheMatch ? ` · Player of the match: ${match.playerOfTheMatch}` : ''}
                </p>
              )}
            </>
          )}
        </section>

        {/* ---------- start a match ---------- */}
        <section className="card" aria-labelledby="start-title">
          <h2 id="start-title" className="section-title">Start a new match</h2>

          <div role="radiogroup" aria-label="Match format" className="grid gap-2 sm:grid-cols-3">
            {FORMATS.map((f) => (
              <button
                key={f.id}
                type="button"
                role="radio"
                aria-checked={format === f.id}
                onClick={() => setFormat(f.id)}
                className={`rounded-xl border p-3 text-left transition focus-visible:outline-2 focus-visible:outline-live ${
                  format === f.id ? 'border-live bg-live/10' : 'border-ink-600 bg-ink-800 hover:border-slate-400'
                }`}
              >
                <span className={`block font-bold ${format === f.id ? 'text-live' : ''}`}>{f.title}</span>
                <span className="mt-0.5 block text-xs text-slate-400">{f.detail}</span>
              </button>
            ))}
          </div>

          <h3 className="mb-2 mt-5 flex items-center gap-2 text-xs font-semibold uppercase tracking-wider text-slate-400">
            <Gauge size={14} aria-hidden="true" /> Simulator speed
          </h3>
          <div role="radiogroup" aria-label="Simulator speed" className="grid grid-cols-3 gap-2">
            {SPEEDS.map((s) => (
              <button
                key={s.id}
                type="button"
                role="radio"
                aria-checked={speed === s.id}
                onClick={() => changeSpeed(s.id)}
                className={`rounded-xl border px-3 py-2.5 text-sm font-semibold transition focus-visible:outline-2 focus-visible:outline-live ${
                  speed === s.id ? 'border-live bg-live/10 text-live' : 'border-ink-600 bg-ink-800 text-slate-200 hover:border-slate-400'
                }`}
              >
                {s.label} <span className="text-xs font-normal text-slate-400">{s.detail}</span>
              </button>
            ))}
          </div>
          <p className="mt-2 text-xs text-slate-500">
            A Test can run up to 450 overs. Use Fast or Turbo to see a full match in minutes. Speed applies live.
          </p>

          <button
            type="button"
            className="btn-primary mt-4 w-full sm:w-auto"
            disabled={busy}
            onClick={() => setConfirm('start')}
          >
            <Play size={16} aria-hidden="true" /> Start new {FORMATS.find((f) => f.id === format)?.title} match
          </button>
        </section>

        {/* ---------- other controls ---------- */}
        <section className="card" aria-labelledby="control-title">
          <h2 id="control-title" className="section-title">Controls</h2>
          <div className="flex flex-wrap gap-2">
            <button
              type="button"
              disabled={busy}
              onClick={() => setConfirm('reset')}
              className="inline-flex items-center gap-2 rounded-xl border border-ink-600 bg-ink-800 px-4 py-2.5 text-sm font-semibold hover:border-slate-400 focus-visible:outline-2 focus-visible:outline-live disabled:opacity-50"
            >
              <RotateCcw size={16} aria-hidden="true" /> Reset simulation
            </button>
            <button
              type="button"
              disabled={busy || finished}
              onClick={() => setConfirm('abandon')}
              className="inline-flex items-center gap-2 rounded-xl border border-red-500/40 bg-red-500/10 px-4 py-2.5 text-sm font-semibold text-red-300 hover:bg-red-500/20 focus-visible:outline-2 focus-visible:outline-red-400 disabled:opacity-50"
            >
              <Square size={16} aria-hidden="true" /> Abandon match
            </button>
            <button
              type="button"
              disabled={busy || finished}
              onClick={() => setConfirm('noResult')}
              className="inline-flex items-center gap-2 rounded-xl border border-ink-600 bg-ink-800 px-4 py-2.5 text-sm font-semibold hover:border-slate-400 focus-visible:outline-2 focus-visible:outline-live disabled:opacity-50"
            >
              No result
            </button>
          </div>

          {confirm && (
            <div className="mt-4 rounded-xl border border-gold/40 bg-gold/10 p-4" role="alertdialog" aria-labelledby="confirm-title">
              <p id="confirm-title" className="font-semibold text-gold">{ACTIONS[confirm].title}?</p>
              <p className="mt-1 text-sm text-slate-300">
                {ACTIONS[confirm].warning}
                {confirm === 'start' && ` A new ${format} match will begin with a fresh toss.`}
              </p>
              <div className="mt-3 flex gap-2">
                <button type="button" className="btn-primary" disabled={busy} onClick={() => run(confirm)}>
                  {busy && <Loader2 className="animate-spin" size={16} aria-hidden="true" />} Confirm
                </button>
                <button
                  type="button"
                  disabled={busy}
                  onClick={() => setConfirm(null)}
                  className="rounded-xl border border-ink-600 px-4 py-2.5 text-sm text-slate-200 hover:bg-ink-800 focus-visible:outline-2 focus-visible:outline-live"
                >
                  Cancel
                </button>
              </div>
            </div>
          )}

          {message && (
            <p
              role={message.type === 'error' ? 'alert' : 'status'}
              className={`mt-4 flex items-center gap-2 rounded-xl px-3 py-2 text-sm ${
                message.type === 'error' ? 'bg-red-500/10 text-red-300' : 'bg-live/10 text-live'
              }`}
            >
              {message.type === 'error' ? <AlertCircle size={16} aria-hidden="true" /> : <CheckCircle2 size={16} aria-hidden="true" />}
              {message.text}
            </p>
          )}
        </section>
      </main>
    </div>
  );
}