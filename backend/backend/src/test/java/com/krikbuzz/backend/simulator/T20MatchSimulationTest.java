package com.krikbuzz.backend.simulator;

import com.krikbuzz.backend.ball.BallService.NewBall;
import com.krikbuzz.backend.match.MatchFormat;
import com.krikbuzz.backend.match.MatchRules;
import com.krikbuzz.backend.match.MatchRules.EndReason;
import com.krikbuzz.backend.match.MatchRules.Outcome;
import com.krikbuzz.backend.match.MatchRules.Score;
import com.krikbuzz.backend.simulator.BallGenerator.InningsState;
import org.junit.jupiter.api.RepeatedTest;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;

class T20MatchSimulationTest {

    private final BallGenerator generator = new BallGenerator(new TeamRosters());

    @RepeatedTest(100)
    void aFullT20MatchHasExactlyTwoValidInningsAndAConsistentResult() {
        String[] teams = {"India", "Australia"};
        List<Score> done = new ArrayList<>();
        Outcome outcome = null;

        for (int n = 1; n <= 2; n++) {
            String batting = teams[(n - 1) % 2];
            String bowling = teams[n % 2];
            Integer target = MatchRules.chaseTarget(MatchFormat.T20, done, batting, n);
            InningsState st = generator.newInnings(n, batting, bowling, MatchFormat.T20, target);

            int runs = 0;
            int wickets = 0;
            int legal = 0;
            EndReason reason = null;
            for (int guard = 0; guard < 2000 && reason == null; guard++) {
                NewBall nb = generator.generate("demo", st);
                generator.apply(st, nb.runs(), nb.extras(), nb.extraType(), nb.wicket(), nb.legalDelivery());
                runs += nb.runs() + nb.extras();
                wickets += nb.wicket() ? 1 : 0;
                legal += nb.legalDelivery() ? 1 : 0;

                Score current = new Score(n, batting, runs, wickets, legal, false, false, target);
                List<Score> all = new ArrayList<>(done);
                all.add(current);
                Optional<EndReason> end = MatchRules.inningsEnd(MatchFormat.T20, all, current);
                reason = end.orElse(null);
            }

            assertThat(reason).as("innings %d must end", n).isNotNull();
            assertThat(legal).isLessThanOrEqualTo(120);
            assertThat(wickets).isLessThanOrEqualTo(10);
            done.add(new Score(n, batting, runs, wickets, legal, true, false, target));

            Optional<Outcome> result = MatchRules.outcome(MatchFormat.T20, done, reason);
            if (n == 1) {
                assertThat(result).as("no result after the first innings").isEmpty();
            } else {
                assertThat(result).as("result after the second innings").isPresent();
                outcome = result.get();
            }
        }

        assertThat(done).hasSize(2);
        Score first = done.get(0);
        Score second = done.get(1);
        if (second.runs() > first.runs()) {
            assertThat(outcome.winner()).isEqualTo(second.team());
        } else if (second.runs() < first.runs()) {
            assertThat(outcome.winner()).isEqualTo(first.team());
        } else {
            assertThat(outcome.winner()).isNull();
        }
    }

    @Test
    void strikeChangesAfterOddRunsAndAtTheEndOfAnOver() {
        InningsState st = generator.newInnings(1, "India", "Australia", MatchFormat.T20, null);
        assertThat(st.striker()).isEqualTo(0);

        generator.apply(st, 1, 0, null, false, true);          // single -> strike changes
        assertThat(st.striker()).isEqualTo(1);

        for (int i = 0; i < 4; i++) {
            generator.apply(st, 0, 0, null, false, true);      // dots: no change
        }
        assertThat(st.striker()).isEqualTo(1);

        generator.apply(st, 0, 0, null, false, true);          // 6th legal ball: end of over
        assertThat(st.striker()).isEqualTo(0);
    }

    @Test
    void widesAndNoBallsAreNotLegalAndByesRotateTheStrike() {
        InningsState st = generator.newInnings(1, "India", "Australia", MatchFormat.T20, null);

        generator.apply(st, 0, 1, "WIDE", false, false);
        assertThat(st.legalBalls()).isZero();
        assertThat(st.striker()).isEqualTo(0);
        assertThat(st.runs()).isEqualTo(1);

        generator.apply(st, 0, 1, "BYE", false, true);         // one bye: legal, strike rotates
        assertThat(st.legalBalls()).isEqualTo(1);
        assertThat(st.striker()).isEqualTo(1);
    }

    @Test
    void aWicketBringsInTheNextBatterInOrder() {
        InningsState st = generator.newInnings(1, "India", "Australia", MatchFormat.T20, null);
        generator.apply(st, 0, 0, null, true, true);
        assertThat(st.wickets()).isEqualTo(1);
        assertThat(st.striker()).isEqualTo(2);
        assertThat(st.nonStriker()).isEqualTo(1);
    }

    @RepeatedTest(30)
    void theBowlerChangesAfterEveryCompletedOver() {
        InningsState st = generator.newInnings(1, "India", "Australia", MatchFormat.T20, null);
        Map<Integer, String> bowlerByOver = new HashMap<>();
        for (int i = 0; i < 400 && st.legalBalls() < 120 && st.wickets() < 10; i++) {
            NewBall nb = generator.generate("demo", st);
            String previous = bowlerByOver.putIfAbsent(nb.overNumber(), nb.bowler());
            if (previous != null) {
                assertThat(nb.bowler()).as("one bowler per over").isEqualTo(previous);
            }
            generator.apply(st, nb.runs(), nb.extras(), nb.extraType(), nb.wicket(), nb.legalDelivery());
        }
        bowlerByOver.forEach((over, bowler) -> {
            if (bowlerByOver.containsKey(over + 1)) {
                assertThat(bowlerByOver.get(over + 1)).isNotEqualTo(bowler);
            }
        });
    }
}