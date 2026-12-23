import { useCallback, useEffect, useRef, useState } from 'react';
import { errorMessage, matchApi } from '../services/api.js';
import { applyBallToScorecard } from '../utils/scorecard.js';

const RECONCILE_MS = 60000;

/**
 * Scorecard state for the Scorecard tab.
 * - REST gives the initial snapshot (and recovery after reconnects / innings changes).
 * - Live balls from the existing WebSocket buffer are applied incrementally, de-duplicated by seq.
 * - `selected === null` means "follow the latest innings".
 */
export function useScorecard(matchId, balls, socketStatus) {
  const [selected, setSelected] = useState(null);
  const [scorecard, setScorecard] = useState(null);
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState(null);

  const selectedRef = useRef(null);
  const requestRef = useRef(0);
  const refetchingRef = useRef(false);
  const previousStatusRef = useRef(socketStatus);

  selectedRef.current = selected;

  const load = useCallback(
    async ({ silent = false } = {}) => {
      const requestId = ++requestRef.current;
      if (!silent) setLoading(true);
      try {
        const { data } = await matchApi.getScorecard(selectedRef.current ?? undefined, matchId);
        if (requestId === requestRef.current) {
          setScorecard(data);
          setError(null);
        }
      } catch (err) {
        if (requestId === requestRef.current) setError(errorMessage(err, 'Could not load the scorecard.'));
      } finally {
        if (requestId === requestRef.current) setLoading(false);
        refetchingRef.current = false;
      }
    },
    [matchId],
  );

  // Initial load and whenever the viewed innings changes.
  useEffect(() => {
    load();
  }, [selected, load]);

  // Apply live balls (only while following the latest innings).
  useEffect(() => {
    if (!scorecard || selected !== null) return;

    const pending = balls.filter((b) => b.seq > scorecard.lastSeq);
    if (pending.length === 0) return;

    const needsRefetch = () => {
      if (!refetchingRef.current) {
        refetchingRef.current = true;
        load({ silent: true });
      }
    };

    // A hole between the snapshot and the buffered balls, or a new innings: take a fresh snapshot.
    if (pending[0].seq > scorecard.lastSeq + 1) return needsRefetch();

    let next = scorecard;
    for (const ball of pending) {
      if (ball.innings !== next.innings) return needsRefetch();
      next = applyBallToScorecard(next, ball, balls);
    }
    setScorecard(next);
  }, [balls, scorecard, selected, load]);

  // Reconnect recovery: once the socket is live again, reconcile with the server.
  useEffect(() => {
    if (previousStatusRef.current !== 'live' && socketStatus === 'live') {
      load({ silent: true });
    }
    previousStatusRef.current = socketStatus;
  }, [socketStatus, load]);

  // Slow safety-net reconcile.
  useEffect(() => {
    const interval = setInterval(() => load({ silent: true }), RECONCILE_MS);
    return () => clearInterval(interval);
  }, [load]);

  const selectInnings = useCallback(
    (innings) => {
      const latest = scorecard?.latestInnings;
      setSelected(innings === latest ? null : innings);
    },
    [scorecard?.latestInnings],
  );

  return { scorecard, loading, error, selectInnings, reload: load };
}