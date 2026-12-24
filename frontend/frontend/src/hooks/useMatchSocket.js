import { useCallback, useEffect, useRef, useState } from 'react';
import { matchApi, errorMessage } from '../services/api.js';
import { MatchSocket } from '../services/websocket.js';

const MAX_BALLS = 200;
const INITIAL_BALLS = 60;

const isOverEnd = (ball) => (ball.legalDelivery && ball.ball === 6) || ball.wicket;

/**
 * Loads the recent balls over REST, then follows the live WebSocket from the last received seq.
 * - `lastSeqRef` is the single source of truth for de-duplication and for the reconnect `since`.
 * - A gap in the live stream triggers a REST catch-up, so balls are never skipped or shown twice.
 * - `matchState` frames (toss, innings start/break, completion, result, admin reset) are exposed via
 *   `matchUpdate` / `stateTick`; `resetTick` increments when an admin resets the match.
 */
export function useMatchSocket(matchId) {
  const [balls, setBalls] = useState([]);
  const [status, setStatus] = useState('connecting');
  const [chatMessages, setChatMessages] = useState([]);
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState(null);
  const [ballTick, setBallTick] = useState(0);
  const [overTick, setOverTick] = useState(0);
  const [resetTick, setResetTick] = useState(0);
  const [matchUpdate, setMatchUpdate] = useState(null); // CHANGE 1: new
  const [stateTick, setStateTick] = useState(0);        // CHANGE 1: new

  const lastSeqRef = useRef(0);
  const gapFillRef = useRef(false);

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
          setChatMessages((prev) => (prev.some((m) => m.id === message.id) ? prev : [...prev, message].slice(-200)));
          break;
        case 'matchState': // CHANGE 2: new case
          if (message.event === 'MATCH_RESET') {
            // lastSeqRef is kept on purpose: sequence numbers keep increasing across resets
            setBalls([]);
            setResetTick((t) => t + 1);
          }
          setMatchUpdate(message);
          setStateTick((t) => t + 1);
          break;
        default:
          break;
      }
    },
    [applyBalls, fillGap],
  );

  useEffect(() => {
    let cancelled = false;
    let socket = null;

    (async () => {
      try {
        const { data } = await matchApi.getRecentBalls(INITIAL_BALLS, matchId);
        if (cancelled) return;
        applyBalls(data.balls, { live: false });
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
    resetTick,   // CHANGE 3: now returned
    matchUpdate, // CHANGE 3: new
    stateTick,   // CHANGE 3: new
    lastBall: balls.length > 0 ? balls[balls.length - 1] : null,
  };
}