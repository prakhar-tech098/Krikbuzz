package com.krikbuzz.backend.match;

import com.krikbuzz.backend.entity.Match;

/** Published inside the transaction that changes match state; broadcast after commit. */
public record MatchStateChangedEvent(String matchId, String event, Snapshot match) {

    /** Field names match the Match JSON returned by GET /api/matches/{id}. */
    public record Snapshot(String id, String teamA, String teamB, String status, String format,
                           Integer currentInnings, Integer inningsLimit, Integer oversPerInnings,
                           Integer target, String winner, String result, String playerOfTheMatch,
                           String tossWinner, String tossDecision, String activeCycleId, Long cycleNumber) {

        public static Snapshot from(Match m) {
            MatchFormat f = MatchLifecycleService.formatOf(m);
            return new Snapshot(m.getId(), m.getTeamA(), m.getTeamB(), m.getStatus(), f.name(),
                    m.getCurrentInnings(),
                    m.getInningsLimit() != null ? m.getInningsLimit() : f.maxInnings(),
                    m.getOversPerInnings() != null || !f.isLimitedOvers() ? m.getOversPerInnings() : f.oversPerInnings(),
                    m.getTarget(), m.getWinner(), m.getResult(), m.getPlayerOfTheMatch(),
                    m.getTossWinner(), m.getTossDecision(), m.getActiveCycleId(), m.getCycleNumber());
        }
    }
}