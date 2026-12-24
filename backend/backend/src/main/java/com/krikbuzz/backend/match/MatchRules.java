package com.krikbuzz.backend.match;

import java.util.List;
import java.util.Optional;

public final class MatchRules {

    public static final int MAX_WICKETS = 10;
    public static final int FOLLOW_ON_LEAD = 200;

    public enum EndReason { ALL_OUT, OVERS_COMPLETE, TARGET_REACHED, DECLARED, TIME_UP }

    public enum OutcomeType { WIN_BY_RUNS, WIN_BY_WICKETS, WIN_BY_INNINGS, TIE, DRAW }

    public record Score(int innings, String team, int runs, int wickets, int legalBalls,
                        boolean completed, boolean declared, Integer target) {
    }

    /** winner is null for a tie or a draw. */
    public record Outcome(OutcomeType type, String winner, String text) {
    }

    private MatchRules() {
    }

    public static String opponent(String teamA, String teamB, String team) {
        return team.equals(teamA) ? teamB : teamA;
    }

    /**
     * Why (if at all) the current innings ends now. {@code innings} must contain every innings of the match
     * including {@code current} with its up-to-date totals.
     */
    public static Optional<EndReason> inningsEnd(MatchFormat format, List<Score> innings, Score current) {
        if (current.target() != null && current.runs() >= current.target()) {
            return Optional.of(EndReason.TARGET_REACHED);
        }
        if (current.wickets() >= MAX_WICKETS) {
            return Optional.of(EndReason.ALL_OUT);
        }
        if (format.isLimitedOvers() && current.legalBalls() >= format.ballsPerInnings()) {
            return Optional.of(EndReason.OVERS_COMPLETE);
        }
        if (current.declared()) {
            return Optional.of(EndReason.DECLARED);
        }
        if (format == MatchFormat.TEST) {
            int totalBalls = innings.stream().mapToInt(Score::legalBalls).sum();
            if (totalBalls >= MatchFormat.TEST_MAX_TOTAL_OVERS * 6) {
                return Optional.of(EndReason.TIME_UP);
            }
        }
        return Optional.empty();
    }

    /**
     * Runs the batting side needs to win. Only the last possible innings is a chase: T20/ODI innings 2,
     * Test innings 4. Target = opponent total - own earlier runs + 1.
     */
    public static Integer chaseTarget(MatchFormat format, List<Score> done, String battingTeam, int inningsNumber) {
        if (inningsNumber != format.maxInnings()) {
            return null;
        }
        int opponent = done.stream().filter(s -> !s.team().equals(battingTeam) && s.innings() < inningsNumber)
                .mapToInt(Score::runs).sum();
        int own = done.stream().filter(s -> s.team().equals(battingTeam) && s.innings() < inningsNumber)
                .mapToInt(Score::runs).sum();
        return opponent - own + 1;
    }

    /** Test only: after innings 2 the leading side may enforce the follow-on if it leads by 200 or more. */
    public static boolean followOnAvailable(MatchFormat format, List<Score> done) {
        if (format != MatchFormat.TEST || done.size() != 2) {
            return false;
        }
        return done.get(0).runs() - done.get(1).runs() >= FOLLOW_ON_LEAD;
    }

    /** Who bats next, given the innings completed so far. Never produces an innings beyond the format limit. */
    public static String nextBattingTeam(MatchFormat format, String teamA, String teamB,
                                         List<Score> done, boolean followOn) {
        Score last = done.get(done.size() - 1);
        if (format == MatchFormat.TEST && done.size() == 2 && followOn) {
            return last.team();
        }
        return opponent(teamA, teamB, last.team());
    }

    /**
     * The result, if the innings that just ended settles the match. {@code done} holds all completed innings
     * including the one that just ended.
     */
    public static Optional<Outcome> outcome(MatchFormat format, List<Score> done, EndReason lastReason) {
        Score last = done.get(done.size() - 1);

        if (lastReason == EndReason.TARGET_REACHED) {
            return Optional.of(winByWickets(last));
        }

        if (format.isLimitedOvers()) {
            if (done.size() < format.maxInnings()) {
                return Optional.empty();
            }
            Score first = done.get(0);
            int diff = first.runs() - last.runs();
            if (diff > 0) {
                return Optional.of(winByRuns(first.team(), diff));
            }
            if (diff == 0) {
                return Optional.of(tie());
            }
            return Optional.of(winByWickets(last));
        }

        // ----- Test -----
        if (lastReason == EndReason.TIME_UP) {
            return Optional.of(draw());
        }
        int n = done.size();

        // Follow-on: the side batting innings 2 and 3 is all out again still behind -> innings victory
        if (n == 3 && done.get(2).team().equals(done.get(1).team())) {
            String followingOn = done.get(1).team();
            int deficitTotal = total(done, followingOn);
            String leader = other(done, followingOn);
            int leaderTotal = total(done, leader);
            if (deficitTotal < leaderTotal) {
                return Optional.of(new Outcome(OutcomeType.WIN_BY_INNINGS, leader,
                        leader + " won by an innings and " + runsText(leaderTotal - deficitTotal)));
            }
            return Optional.empty();
        }

        if (n == MatchFormat.TEST.maxInnings()) {
            String chasing = last.team();
            String defending = other(done, chasing);
            int chasingTotal = total(done, chasing);
            int defendingTotal = total(done, defending);
            if (chasingTotal < defendingTotal) {
                return Optional.of(winByRuns(defending, defendingTotal - chasingTotal));
            }
            if (chasingTotal == defendingTotal) {
                return Optional.of(tie());
            }
            return Optional.of(winByWickets(last));
        }
        return Optional.empty();
    }

    // ---------- helpers ----------

    private static int total(List<Score> done, String team) {
        return done.stream().filter(s -> s.team().equals(team)).mapToInt(Score::runs).sum();
    }

    private static String other(List<Score> done, String team) {
        return done.stream().map(Score::team).filter(t -> !t.equals(team)).findFirst().orElse(team);
    }

    private static Outcome winByWickets(Score chasing) {
        int margin = MAX_WICKETS - chasing.wickets();
        return new Outcome(OutcomeType.WIN_BY_WICKETS, chasing.team(),
                chasing.team() + " won by " + margin + (margin == 1 ? " wicket" : " wickets"));
    }

    private static Outcome winByRuns(String winner, int margin) {
        return new Outcome(OutcomeType.WIN_BY_RUNS, winner, winner + " won by " + runsText(margin));
    }

    private static Outcome tie() {
        return new Outcome(OutcomeType.TIE, null, "Match tied");
    }

    private static Outcome draw() {
        return new Outcome(OutcomeType.DRAW, null, "Match drawn");
    }

    private static String runsText(int runs) {
        return runs + (runs == 1 ? " run" : " runs");
    }
}