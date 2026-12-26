import { useCallback, useEffect, useRef, useState } from 'react';
import { AlertCircle, Bot, ClipboardList, Loader2, MessageSquare, Mic, Target, Trophy } from 'lucide-react';
import Navbar from '../components/Navbar.jsx';
import MatchHeader from '../components/MatchHeader.jsx';
import InningsSelector from '../components/InningsSelector.jsx';
import BattingScorecard from '../components/BattingScorecard.jsx';
import FallOfWickets from '../components/FallOfWickets.jsx';
import BowlingScorecard from '../components/BowlingScorecard.jsx';
import Scoreboard from '../components/Scoreboard.jsx';
import BallFeed from '../components/BallFeed.jsx';
import PredictionPanel from '../components/PredictionPanel.jsx';
import Leaderboard from '../components/Leaderboard.jsx';
import ChatPanel from '../components/ChatPanel.jsx';
import AskMatch from '../components/AskMatch.jsx';
import { useMatchSocket } from '../hooks/useMatchSocket.js';
import { useScorecard } from '../hooks/useScorecard.js';
import { MATCH_ID, matchApi, errorMessage } from '../services/api.js';

const TABS = [
  { id: 'scorecard', label: 'Scorecard', icon: ClipboardList },
  { id: 'commentary', label: 'Commentary', icon: Mic },
  { id: 'predictions', label: 'Predict', icon: Target },
  { id: 'leaderboard', label: 'Leaderboard', icon: Trophy },
  { id: 'chat', label: 'Chat', icon: MessageSquare },
  { id: 'ask', label: 'Ask AI', icon: Bot },
];

const FINISHED = ['COMPLETED', 'ABANDONED', 'NO_RESULT'];

export default function Scorecard() {
  const [tab, setTab] = useState('scorecard'); // the scorecard is always the first screen
  const [match, setMatch] = useState(null);
  const [scoreboard, setScoreboard] = useState(null);
  const [scoreboardError, setScoreboardError] = useState(null);

  const cycleId = match?.activeCycleId ?? null;

  const { balls, status, loading, error, chatMessages, ballTick, overTick, lastBall, matchUpdate, stateTick } =
    useMatchSocket(MATCH_ID, cycleId);
  const sc = useScorecard(MATCH_ID, balls, status, stateTick);
  const { latest, viewed } = sc;

  // ----- match (status, format, toss, target, winner, result, active cycle) -----
  const loadMatch = useCallback(() => {
    matchApi
      .getMatch()
      .then(({ data }) => setMatch(data))
      .catch((err) => setScoreboardError(errorMessage(err, 'Could not load match details.')));
  }, []);

  useEffect(() => {
    loadMatch();
    const interval = setInterval(loadMatch, 30000);
    return () => clearInterval(interval);
  }, [loadMatch]);

  useEffect(() => {
    if (status === 'live') loadMatch(); // reconnect recovery (also picks up a missed new match)
  }, [status, loadMatch]);

  // Lifecycle frames (toss, innings start/break, match_completed, new_match) update the match immediately.
  useEffect(() => {
    if (matchUpdate?.match) setMatch((prev) => ({ ...(prev ?? {}), ...matchUpdate.match }));
  }, [matchUpdate]);

  // ----- /scoreboard of the latest innings (commentary tab) -----
  const inFlight = useRef(false);
  const pending = useRef(false);

  const refreshScoreboard = useCallback(async () => {
    if (inFlight.current) {
      pending.current = true;
      return;
    }
    inFlight.current = true;
    try {
      const { data } = await matchApi.getScoreboard();
      setScoreboard(data);
      setScoreboardError(null);
    } catch (err) {
      setScoreboardError(errorMessage(err, 'Could not load the scoreboard.'));
    } finally {
      inFlight.current = false;
      if (pending.current) {
        pending.current = false;
        refreshScoreboard();
      }
    }
  }, []);

  useEffect(() => {
    refreshScoreboard();
    const interval = setInterval(refreshScoreboard, 15000);
    return () => clearInterval(interval);
  }, [refreshScoreboard]);

  useEffect(() => {
    if (ballTick > 0 || stateTick > 0) refreshScoreboard();
  }, [ballTick, stateTick, refreshScoreboard]);

  // A new match starts at 0/0: drop the previous match's scoreboard immediately.
  useEffect(() => {
    setScoreboard(null);
    refreshScoreboard();
  }, [cycleId, refreshScoreboard]);

  const liveInnings = match?.status === 'LIVE' ? match.currentInnings : null;
  const notStarted = latest && latest.innings === 0;
  const panelKey = cycleId ?? 'pending'; // remounts the panels, so predictions, leaderboard and chat start fresh

  return (
    <div className="min-h-screen pb-10">
      <Navbar />

      <main className="mx-auto max-w-5xl space-y-4 px-4 py-5">
        <MatchHeader
          match={match}
          scorecard={latest}
          status={status}
          balls={balls}
          loading={sc.loading}
          error={sc.error}
        />

        {match && FINISHED.includes(match.status) && (
          <p className="flex items-center justify-center gap-2 text-center text-xs text-slate-400" role="status">
            <Loader2 className="animate-spin" size={14} aria-hidden="true" />
            Next match starting shortly…
          </p>
        )}

        <div
          role="tablist"
          aria-label="Match sections"
          className="sticky top-[65px] z-20 -mx-4 flex gap-1 overflow-x-auto border-b border-ink-700 bg-ink-950/90 px-4 backdrop-blur [scrollbar-width:none]"
        >
          {TABS.map(({ id, label, icon: Icon }) => (
            <button
              key={id}
              id={`tab-${id}`}
              type="button"
              role="tab"
              aria-selected={tab === id}
              aria-controls={`panel-${id}`}
              onClick={() => setTab(id)}
              className={`inline-flex shrink-0 items-center gap-2 border-b-2 px-3.5 py-3 text-sm font-medium transition focus-visible:outline-2 focus-visible:outline-live ${
                tab === id ? 'border-live text-live' : 'border-transparent text-slate-400 hover:text-white'
              }`}
            >
              <Icon size={16} aria-hidden="true" />
              {label}
            </button>
          ))}
        </div>

        <div id={`panel-${tab}`} role="tabpanel" aria-labelledby={`tab-${tab}`}>
          {tab === 'scorecard' && (
            <div className="space-y-4">
              {sc.error && latest && (
                <p className="flex items-center gap-2 rounded-xl bg-red-500/10 px-3 py-2 text-sm text-red-300" role="alert">
                  <AlertCircle size={16} aria-hidden="true" /> {sc.error}
                </p>
              )}

              {!latest && (
                <p className="flex items-center gap-2 py-8 text-sm text-slate-400">
                  <Loader2 className="animate-spin" size={18} aria-hidden="true" />
                  {sc.error ? sc.error : 'Loading scorecard…'}
                </p>
              )}

              {notStarted && (
                <p className="card text-sm text-slate-300">
                  The scorecard appears as soon as the toss is done and the first innings begins.
                </p>
              )}

              {latest && !notStarted && (
                <>
                  <div className="card p-0">
                    <InningsSelector
                      inningsList={latest.inningsList}
                      current={viewed?.innings ?? latest.innings}
                      liveInnings={liveInnings}
                      onSelect={sc.selectInnings}
                    />
                  </div>

                  {sc.viewedLoading || !viewed ? (
                    <p className="flex items-center gap-2 py-6 text-sm text-slate-400">
                      <Loader2 className="animate-spin" size={18} aria-hidden="true" /> Loading innings…
                    </p>
                  ) : (
                    <>
                      <BattingScorecard scorecard={viewed} />
                      <FallOfWickets fallOfWickets={viewed.fallOfWickets} />
                      <BowlingScorecard bowling={viewed.bowling} />
                    </>
                  )}
                </>
              )}
            </div>
          )}

          {tab === 'commentary' && (
            <div className="space-y-4">
              <Scoreboard
                match={match}
                scoreboard={scoreboard}
                battingTeam={latest?.battingTeam}
                lastBall={lastBall}
                balls={balls}
                status={status}
                loading={loading}
                error={scoreboardError || error}
              />
              <BallFeed balls={balls} loading={loading} error={error} />
            </div>
          )}

          {tab === 'predictions' && (
            <PredictionPanel key={`p-${panelKey}`} match={match} lastBall={lastBall} overTick={overTick} />
          )}
          {tab === 'leaderboard' && <Leaderboard key={`l-${panelKey}`} overTick={overTick} />}
          {tab === 'chat' && <ChatPanel key={`c-${panelKey}`} liveMessages={chatMessages} />}
          {tab === 'ask' && <AskMatch />}
        </div>
      </main>
    </div>
  );
}