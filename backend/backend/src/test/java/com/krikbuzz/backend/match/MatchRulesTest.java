package com.krikbuzz.backend.match;

import com.krikbuzz.backend.match.MatchRules.EndReason;
import com.krikbuzz.backend.match.MatchRules.Outcome;
import com.krikbuzz.backend.match.MatchRules.OutcomeType;
import com.krikbuzz.backend.match.MatchRules.Score;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;

class MatchRulesTest {

    private static Score score(int innings, String team, int runs, int wickets, int balls) {
        return new Score(innings, team, runs, wickets, balls, true, false, null);
    }

    private static Score live(int innings, String team, int runs, int wickets, int balls, Integer target) {
        return new Score(innings, team, runs, wickets, balls, false, false, target);
    }

    private static Optional<EndReason> end(MatchFormat f, List<Score> done, Score current) {
        List<Score> all = new ArrayList<>(done);
        all.add(current);
        return MatchRules.inningsEnd(f, all, current);
    }

    // ---------------- limited overs ----------------

    @Test
    void t20InningsEndsAfterTwentyOvers() {
        assertThat(end(MatchFormat.T20, List.of(), live(1, "India", 150, 4, 119, null))).isEmpty();
        assertThat(end(MatchFormat.T20, List.of(), live(1, "India", 151, 4, 120, null)))
                .contains(EndReason.OVERS_COMPLETE);
    }

    @Test
    void inningsEndsWhenAllOut() {
        assertThat(end(MatchFormat.T20, List.of(), live(1, "India", 90, 10, 70, null))).contains(EndReason.ALL_OUT);
    }

    @Test
    void odiInningsEndsAfterFiftyOvers() {
        assertThat(end(MatchFormat.ODI, List.of(), live(1, "India", 250, 6, 299, null))).isEmpty();
        assertThat(end(MatchFormat.ODI, List.of(), live(1, "India", 251, 6, 300, null)))
                .contains(EndReason.OVERS_COMPLETE);
    }

    @Test
    void chaseEndsTheMomentTheTargetIsReached() {
        List<Score> done = List.of(score(1, "India", 185, 6, 120));
        Integer target = MatchRules.chaseTarget(MatchFormat.T20, done, "Australia", 2);
        assertThat(target).isEqualTo(186);
        assertThat(end(MatchFormat.T20, done, live(2, "Australia", 185, 5, 110, target))).isEmpty();
        assertThat(end(MatchFormat.T20, done, live(2, "Australia", 186, 5, 111, target)))
                .contains(EndReason.TARGET_REACHED);
    }

    @Test
    void onlyTheFinalInningsIsAChase() {
        assertThat(MatchRules.chaseTarget(MatchFormat.T20, List.of(), "India", 1)).isNull();
        assertThat(MatchRules.chaseTarget(MatchFormat.TEST, List.of(score(1, "India", 300, 10, 500)), "Australia", 2))
                .isNull();
    }

    @Test
    void formatsNeverAllowAThirdLimitedOversInnings() {
        assertThat(MatchFormat.T20.maxInnings()).isEqualTo(2);
        assertThat(MatchFormat.ODI.maxInnings()).isEqualTo(2);
        assertThat(MatchFormat.TEST.maxInnings()).isEqualTo(4);
    }

    @Test
    void firstInningsNeverProducesAResult() {
        List<Score> done = List.of(score(1, "India", 185, 6, 120));
        assertThat(MatchRules.outcome(MatchFormat.T20, done, EndReason.OVERS_COMPLETE)).isEmpty();
    }

    @Test
    void defendingSideWinsByRuns() {
        List<Score> done = List.of(score(1, "India", 185, 6, 120), score(2, "Australia", 172, 9, 120));
        Outcome o = MatchRules.outcome(MatchFormat.T20, done, EndReason.OVERS_COMPLETE).orElseThrow();
        assertThat(o.type()).isEqualTo(OutcomeType.WIN_BY_RUNS);
        assertThat(o.winner()).isEqualTo("India");
        assertThat(o.text()).isEqualTo("India won by 13 runs");
    }

    @Test
    void chasingSideWinsByWickets() {
        List<Score> done = List.of(score(1, "India", 150, 8, 120), score(2, "Australia", 151, 6, 100));
        Outcome o = MatchRules.outcome(MatchFormat.T20, done, EndReason.TARGET_REACHED).orElseThrow();
        assertThat(o.winner()).isEqualTo("Australia");
        assertThat(o.text()).isEqualTo("Australia won by 4 wickets");
    }

    @Test
    void levelScoresAreATie() {
        List<Score> done = List.of(score(1, "India", 160, 7, 120), score(2, "Australia", 160, 9, 120));
        Outcome o = MatchRules.outcome(MatchFormat.T20, done, EndReason.OVERS_COMPLETE).orElseThrow();
        assertThat(o.type()).isEqualTo(OutcomeType.TIE);
        assertThat(o.winner()).isNull();
        assertThat(o.text()).isEqualTo("Match tied");
    }

    @Test
    void marginsUseSingularForOne() {
        List<Score> byRun = List.of(score(1, "India", 161, 7, 120), score(2, "Australia", 160, 9, 120));
        assertThat(MatchRules.outcome(MatchFormat.T20, byRun, EndReason.OVERS_COMPLETE).orElseThrow().text())
                .isEqualTo("India won by 1 run");
        List<Score> byWicket = List.of(score(1, "India", 150, 7, 120), score(2, "Australia", 151, 9, 119));
        assertThat(MatchRules.outcome(MatchFormat.T20, byWicket, EndReason.TARGET_REACHED).orElseThrow().text())
                .isEqualTo("Australia won by 1 wicket");
    }

    @Test
    void nextBattingTeamIsTheOtherSide() {
        List<Score> done = List.of(score(1, "Australia", 150, 7, 120));
        assertThat(MatchRules.nextBattingTeam(MatchFormat.T20, "India", "Australia", done, false)).isEqualTo("India");
    }

    // ---------------- Test cricket ----------------

    @Test
    void testInningsIsNotLimitedByOvers() {
        assertThat(end(MatchFormat.TEST, List.of(), live(1, "India", 400, 5, 1000, null))).isEmpty();
    }

    @Test
    void testDrawsWhenTheTimeLimitIsReached() {
        List<Score> done = List.of(score(1, "India", 400, 10, 900), score(2, "Australia", 300, 10, 800),
                score(3, "India", 200, 4, 600));
        Score current = live(4, "Australia", 100, 2, 400, 301);
        assertThat(end(MatchFormat.TEST, done, current)).contains(EndReason.TIME_UP);
        assertThat(MatchRules.outcome(MatchFormat.TEST, withCompleted(done, current), EndReason.TIME_UP).orElseThrow().text())
                .isEqualTo("Match drawn");
    }

    @Test
    void followOnIsOfferedAtALeadOfTwoHundred() {
        assertThat(MatchRules.followOnAvailable(MatchFormat.TEST,
                List.of(score(1, "India", 450, 10, 600), score(2, "Australia", 250, 10, 400)))).isTrue();
        assertThat(MatchRules.followOnAvailable(MatchFormat.TEST,
                List.of(score(1, "India", 450, 10, 600), score(2, "Australia", 251, 10, 400)))).isFalse();
        assertThat(MatchRules.followOnAvailable(MatchFormat.T20,
                List.of(score(1, "India", 450, 10, 600), score(2, "Australia", 100, 10, 400)))).isFalse();
    }

    @Test
    void followOnKeepsTheSameSideBatting() {
        List<Score> done = List.of(score(1, "India", 450, 10, 600), score(2, "Australia", 200, 10, 400));
        assertThat(MatchRules.nextBattingTeam(MatchFormat.TEST, "India", "Australia", done, true)).isEqualTo("Australia");
        assertThat(MatchRules.nextBattingTeam(MatchFormat.TEST, "India", "Australia", done, false)).isEqualTo("India");
    }

    @Test
    void inningsVictoryAfterFollowOn() {
        List<Score> done = List.of(score(1, "India", 450, 10, 600), score(2, "Australia", 200, 10, 400),
                score(3, "Australia", 150, 10, 300));
        Outcome o = MatchRules.outcome(MatchFormat.TEST, done, EndReason.ALL_OUT).orElseThrow();
        assertThat(o.type()).isEqualTo(OutcomeType.WIN_BY_INNINGS);
        assertThat(o.text()).isEqualTo("India won by an innings and 100 runs");
    }

    @Test
    void fourthInningsChaseAndResult() {
        List<Score> done = List.of(score(1, "India", 300, 10, 500), score(2, "Australia", 250, 10, 450),
                score(3, "India", 200, 10, 300));
        assertThat(MatchRules.chaseTarget(MatchFormat.TEST, done, "Australia", 4)).isEqualTo(251);

        List<Score> won = withCompleted(done, score(4, "Australia", 251, 6, 400));
        assertThat(MatchRules.outcome(MatchFormat.TEST, won, EndReason.TARGET_REACHED).orElseThrow().text())
                .isEqualTo("Australia won by 4 wickets");

        List<Score> lost = withCompleted(done, score(4, "Australia", 200, 10, 400));
        assertThat(MatchRules.outcome(MatchFormat.TEST, lost, EndReason.ALL_OUT).orElseThrow().text())
                .isEqualTo("India won by 50 runs");
    }

    private static List<Score> withCompleted(List<Score> done, Score last) {
        List<Score> all = new ArrayList<>(done);
        all.add(new Score(last.innings(), last.team(), last.runs(), last.wickets(), last.legalBalls(), true,
                last.declared(), last.target()));
        return all;
    }
}