import { useCallback, useEffect, useRef, useState } from 'react';
import { matchApi, errorMessage } from '../services/api.js';
import { MatchSocket } from '../services/websocket.js';

const MAX_BALLS = 200;
const INITIAL_BALLS = 60;

const isOverEnd = (ball) => (ball.legalDelivery && ball.ball === 6) || ball.wicket;

/**
 * Loads the recent balls over REST, then follows the live WebSocket from the last received seq.
 * - `lastSeqRef` is the single source of truth for de-duplication and for the reconnect `since`.
 *   Sequence numbers keep increasing across match cycles, so it is never reset.
 * - Every ball/chat frame carries `matchCycleId`; a new cycle (new_match frame, a ball of another cycle,
 *   or a changed `activeCycleId`) clears balls and chat so nothing from the old match stays on screen.
 * - A gap in the live stream triggers a REST catch-up (the server only returns the active cycle's balls).
 */
export function useMatchSocket(matchId, activeCycleId) {
  const [balls, setBalls] = useState([]);
  const [status, setStatus] = useState('connecting');
  const [chatMessages, setChatMessages] = useState([]);
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState(null);
  const [ballTick, setBallTick] = useState(0);
  const [overTick, setOverTick] = useState(0);
  const [resetTick, setResetTick] = useState(0);
  const [matchUpdate, setMatchUpdate] = useState(null);
  const [stateTick, setStateTick] = useState(0);

  const lastSeqRef = useRef(0);
  const gapFillRef = useRef(false);
  const cycleRef = useRef(null);

  const resetForCycle = useCallback((cycleId) => {
    cycleRef.current = cycleId;
    setBalls([]);
    setChatMessages([]);
    setResetTick((t) => t + 1);
  }, []);

  const applyBalls = useCallback((incoming, { live }) => {
    const fresh = incoming.filter((b) => b.seq > lastSeqRef.current).sort((a, b) => a.seq - b.seq);
    if (fresh.length === 0) return;

    lastSeqRef.current = fresh[fresh.length - 1].seq;
    setBalls((prev) => [...prev, ...fresh].slice(-MAX_BALLS));

    if (live) {
      setBallTick((t) => t + 1);
      if (fresh.some(isOverEnd)) setOverTick((t) => t + 1);
    }
  }, []);

  const fillGap = useCallback(async () => {
    if (gapFillRef.current) return;
    gapFillRef.current = true;
    try {
      const { data } = await matchApi.getBallsSince(lastSeqRef.current, matchId);
      applyBalls(data.balls, { live: true });
    } catch {
      // the next live ball or reconnect will retry
    } finally {
      gapFillRef.current = false;
    }
  }, [applyBalls, matchId]);

  const handleMessage = useCallback(
    (message) => {
      switch (message.type) {
        case 'ball': {
          if (message.matchCycleId) {
            if (cycleRef.current && cycleRef.current !== message.matchCycleId) {
              resetForCycle(message.matchCycleId); // a ball of a newer match: start from a clean slate
            } else {
              cycleRef.current = message.matchCycleId;
            }
          }
          const last = lastSeqRef.current;
          if (message.seq <= last) return; // duplicate (replay overlap)
          if (last > 0 && message.seq > last + 1) {
            fillGap(); // gap: fetch the missing balls over REST
            return;
          }
          applyBalls([message], { live: true });
          break;
        }
        case 'commentary':
          setBalls((prev) =>
            prev.map((b) => (b.seq === message.seq ? { ...b, aiCommentary: message.aiCommentary } : b)),
          );
          break;
        case 'chat':
          if (message.matchCycleId && cycleRef.current && message.matchCycleId !== cycleRef.current) return;
          setChatMessages((prev) => (prev.some((m) => m.id === message.id) ? prev : [...prev, message].slice(-200)));
          break;
        case 'new_match':
          resetForCycle(message.matchCycleId);
          setMatchUpdate(message);
          setStateTick((t) => t + 1);
          break;
        case 'match_completed':
        case 'matchState':
          setMatchUpdate(message);
          setStateTick((t) => t + 1);
          break;
        default:
          break;
      }
    },
    [applyBalls, fillGap, resetForCycle],
  );

  // The page tells us the active cycle (REST or match-state frame): covers a transition missed while offline.
  useEffect(() => {
    if (!activeCycleId) return;
    if (cycleRef.current && cycleRef.current !== activeCycleId) {
      resetForCycle(activeCycleId);
    } else if (!cycleRef.current) {
      cycleRef.current = activeCycleId;
    }
  }, [activeCycleId, resetForCycle]);

  useEffect(() => {
    let cancelled = false;
    let socket = null;

    (async () => {
      try {
        const { data } = await matchApi.getRecentBalls(INITIAL_BALLS, matchId);
        if (cancelled) return;
        applyBalls(data.balls, { live: false });
        const newest = data.balls[data.balls.length - 1];
        if (newest?.matchCycleId && !cycleRef.current) cycleRef.current = newest.matchCycleId;
        setError(null);
      } catch (err) {
        if (!cancelled) setError(errorMessage(err, 'Could not load recent deliveries.'));
      } finally {
        if (!cancelled) setLoading(false);
      }
      if (cancelled) return;

      socket = new MatchSocket({
        matchId,
        getSince: () => lastSeqRef.current,
        onStatus: setStatus,
        onMessage: handleMessage,
      });
      socket.connect();
    })();

    return () => {
      cancelled = true;
      socket?.close();
    };
  }, [matchId, applyBalls, handleMessage]);

  return {
    balls,
    status,
    loading,
    error,
    chatMessages,
    ballTick,
    overTick,
    resetTick,
    matchUpdate,
    stateTick,
    lastBall: balls.length > 0 ? balls[balls.length - 1] : null,
  };
}