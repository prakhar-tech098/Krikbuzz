import { useCallback, useEffect, useRef, useState } from 'react';
import { errorMessage, matchApi } from '../services/api.js';
import { applyBallToScorecard } from '../utils/scorecard.js';

const RECONCILE_MS = 60000;

/**
 * - `latest`: scorecard of the newest innings; REST snapshot, then live balls from the WebSocket buffer
 *   applied incrementally (de-duplicated by seq). Re-fetched on reconnect, innings change and match-state events.
 * - `viewed`: what the tables show: `latest`, or an earlier innings picked in the selector (static, completed).
 */
export function useScorecard(matchId, balls, socketStatus, stateTick) {
  const [latest, setLatest] = useState(null);
  const [selected, setSelected] = useState(null); // null = follow the latest innings
  const [archive, setArchive] = useState(null);
  const [loading, setLoading] = useState(true);
  const [archiveLoading, setArchiveLoading] = useState(false);
  const [error, setError] = useState(null);

  const requestRef = useRef(0);
  const refetchingRef = useRef(false);
  const previousStatusRef = useRef(socketStatus);

  const loadLatest = useCallback(
    async ({ silent = false } = {}) => {
      const requestId = ++requestRef.current;
      if (!silent) setLoading(true);
      try {
        const { data } = await matchApi.getScorecard(undefined, matchId);
        if (requestId === requestRef.current) {
          setLatest(data);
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

  useEffect(() => {
    loadLatest();
  }, [loadLatest]);

  // An earlier innings chosen in the selector.
  useEffect(() => {
    if (selected === null) {
      setArchive(null);
      return undefined;
    }
    let cancelled = false;
    setArchiveLoading(true);
    matchApi
      .getScorecard(selected, matchId)
      .then(({ data }) => {
        if (!cancelled) setArchive(data);
      })
      .catch((err) => {
        if (!cancelled) setError(errorMessage(err, 'Could not load that innings.'));
      })
      .finally(() => {
        if (!cancelled) setArchiveLoading(false);
      });
    return () => {
      cancelled = true;
    };
  }, [selected, matchId]);

  // Apply live balls to the latest innings.
  useEffect(() => {
    if (!latest) return;

    const refetch = () => {
      if (!refetchingRef.current) {
        refetchingRef.current = true;
        loadLatest({ silent: true });
      }
    };

    const pending = balls.filter((b) => b.seq > latest.lastSeq);
    if (pending.length === 0) return;

    // No innings yet (toss pending), a hole in the stream, or a new innings: take a fresh snapshot.
    if (latest.innings === 0 || pending[0].seq > latest.lastSeq + 1) {
      refetch();
      return;
    }

    let next = latest;
    for (const ball of pending) {
      if (ball.innings !== next.innings) {
        refetch();
        return;
      }
      next = applyBallToScorecard(next, ball, balls);
    }
    setLatest(next);
  }, [balls, latest, loadLatest]);

  // Lifecycle events (innings start/break, completion, declaration, result) -> authoritative snapshot.
  useEffect(() => {
    if (stateTick > 0) loadLatest({ silent: true });
  }, [stateTick, loadLatest]);

  // Reconnect recovery.
  useEffect(() => {
    if (previousStatusRef.current !== 'live' && socketStatus === 'live') {
      loadLatest({ silent: true });
    }
    previousStatusRef.current = socketStatus;
  }, [socketStatus, loadLatest]);

  // Slow safety-net reconcile.
  useEffect(() => {
    const interval = setInterval(() => loadLatest({ silent: true }), RECONCILE_MS);
    return () => clearInterval(interval);
  }, [loadLatest]);

  const selectInnings = useCallback(
    (innings) => {
      setSelected(innings === latest?.innings ? null : innings);
    },
    [latest?.innings],
  );

  // After an admin reset the innings the user was viewing may no longer exist.
  useEffect(() => {
    if (selected !== null && latest && selected > latest.latestInnings) setSelected(null);
  }, [latest, selected]);

  return {
    latest,
    viewed: selected === null ? latest : archive,
    selected,
    selectInnings,
    loading,
    viewedLoading: selected !== null && archiveLoading,
    error,
  };
}
