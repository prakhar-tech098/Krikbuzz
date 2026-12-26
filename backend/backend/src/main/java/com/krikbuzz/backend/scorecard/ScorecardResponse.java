package com.krikbuzz.backend.scorecard;

import java.math.BigDecimal;
import java.util.List;

public record ScorecardResponse(
        String matchId,
        String matchCycleId,
        String status,
        int innings,
        int latestInnings,
        String battingTeam,
        String bowlingTeam,
        int totalRuns,
        int wickets,
        String overs,
        BigDecimal runRate,
        int extras,
        int legalBalls,
        boolean inningsComplete,
        boolean declared,
        String endReason,
        Integer target,
        Integer oversPerInnings,
        long lastSeq,
        String striker,
        String nonStriker,
        ExtrasBreakdown extrasBreakdown,
        List<BatterLine> batting,
        List<BowlerLine> bowling,
        List<FallOfWicket> fallOfWickets,
        List<InningsSummary> inningsList
) {

    public record ExtrasBreakdown(int wides, int noBalls, int byes, int legByes, int total) {
    }

    /** status: BATTING (at the crease, live), NOT_OUT (finished innings), OUT, YET_TO_BAT */
    public record BatterLine(
            String name,
            boolean captain,
            boolean wicketKeeper,
            String status,
            int runs,
            int balls,
            int fours,
            int sixes,
            BigDecimal strikeRate,
            String dismissal,
            String dismissalType,
            String bowler,
            String fielder,
            boolean isOut,
            boolean isDuck,
            boolean onStrike
    ) {
    }

    public record BowlerLine(
            String name,
            String overs,
            int legalBalls,
            int maidens,
            int runs,
            int wickets,
            BigDecimal economy,
            int wides,
            int noBalls
    ) {
    }

    public record FallOfWicket(int wicket, int runs, String over, String batsman) {
    }

    /** One entry per innings that actually exists, in order. */
    public record InningsSummary(int innings, String battingTeam, String bowlingTeam, int runs, int wickets,
                                 String overs, int legalBalls, boolean completed, boolean declared,
                                 String endReason, Integer target) {
    }
}