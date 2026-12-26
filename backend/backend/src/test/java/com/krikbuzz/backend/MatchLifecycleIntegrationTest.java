package com.krikbuzz.backend;

import com.fasterxml.jackson.databind.JsonNode;
import com.krikbuzz.backend.exception.ApiException;
import com.krikbuzz.backend.match.MatchCycle;
import com.krikbuzz.backend.match.MatchFormat;
import com.krikbuzz.backend.support.IntegrationTestBase;
import com.krikbuzz.backend.support.MatchScript;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.data.domain.PageRequest;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class MatchLifecycleIntegrationTest extends IntegrationTestBase {

    @ParameterizedTest
    @EnumSource(value = MatchFormat.class, names = {"T20", "ODI"})
    void aLimitedOversMatchRunsExactlyTwoInningsOfTheFormatLength(MatchFormat format) throws Exception {
        MatchScript m = newScript();
        String id = m.create(format);
        m.start("India", "BAT");
        int balls = format.ballsPerInnings();

        m.legalBalls(balls - 1, 1);
        assertThat(status(id)).isEqualTo("LIVE");              // one ball short of the limit
        m.legalBalls(1, 1);

        JsonNode afterFirst = matchJson(id);
        assertThat(afterFirst.get("status").asText()).isEqualTo("INNINGS_BREAK");
        assertThat(afterFirst.get("target").asInt()).isEqualTo(balls + 1);

        m.nextInnings();
        assertThat(matchJson(id).get("currentInnings").asInt()).isEqualTo(2);
        m.legalBalls(balls, 0);

        JsonNode done = matchJson(id);
        assertThat(done.get("status").asText()).isEqualTo("COMPLETED");
        assertThat(done.get("winner").asText()).isEqualTo("India");
        assertThat(done.get("result").asText()).isEqualTo("India won by " + balls + " runs");
        assertThat(done.get("playerOfTheMatch").asText()).isNotBlank();

        assertThat(get("/api/matches/" + id + "/scorecard", null).body().get("inningsList").size()).isEqualTo(2);
        assertThatThrownBy(() -> m.legal(1)).isInstanceOf(ApiException.class);   // nothing after completion
    }

    @Test
    void anInningsEndsWhenTenWicketsFall() throws Exception {
        MatchScript m = newScript();
        String id = m.create(MatchFormat.T20);
        m.start("India", "BAT");
        for (int i = 0; i < 10; i++) {
            m.wicket("BOWLED", null);
        }

        assertThat(status(id)).isEqualTo("INNINGS_BREAK");
        JsonNode first = get("/api/matches/" + id + "/scorecard?innings=1", null).body();
        assertThat(first.get("endReason").asText()).isEqualTo("ALL_OUT");
        assertThat(first.get("wickets").asInt()).isEqualTo(10);
        assertThat(first.get("legalBalls").asInt()).isEqualTo(10);
    }

    @Test
    void theChaseEndsAsSoonAsTheTargetIsReached() throws Exception {
        MatchScript m = newScript();
        String id = m.create(MatchFormat.T20);
        m.start("India", "BAT");
        m.legalBalls(120, 1);
        m.nextInnings();

        m.legalBalls(20, 6);                                   // 120: still short of 121
        assertThat(status(id)).isEqualTo("LIVE");
        m.legal(1);                                            // 121: target reached on the 21st ball

        JsonNode done = matchJson(id);
        assertThat(done.get("status").asText()).isEqualTo("COMPLETED");
        assertThat(done.get("winner").asText()).isEqualTo("Australia");
        assertThat(done.get("result").asText()).isEqualTo("Australia won by 10 wickets");
        assertThatThrownBy(() -> m.legal(1)).isInstanceOf(ApiException.class);
    }

    @Test
    void levelScoresAreATie() throws Exception {
        MatchScript m = newScript();
        String id = m.create(MatchFormat.T20);
        m.start("India", "BAT");
        m.legalBalls(120, 1);
        m.nextInnings();
        m.legalBalls(120, 1);

        JsonNode done = matchJson(id);
        assertThat(done.get("status").asText()).isEqualTo("COMPLETED");
        assertThat(done.get("result").asText()).isEqualTo("Match tied");
        assertThat(done.get("winner").isNull()).isTrue();
    }

    @Test
    void aFinishedMatchIsArchivedAndANewCycleStartsFreshWhileHistoryRemains() throws Exception {
        MatchScript m = newScript();
        String id = m.create(MatchFormat.T20);
        m.start("India", "BAT");
        m.legalBalls(120, 1);
        m.nextInnings();
        m.legalBalls(120, 0);
        String oldCycle = activeCycle(id);
        long oldMaxSeq = lastSeq(id);

        lifecycle.startNewCycle(id, MatchFormat.T20);

        // the new match: 0/0, 0.0 overs, nothing carried over
        JsonNode fresh = matchJson(id);
        assertThat(fresh.get("status").asText()).isEqualTo("UPCOMING");
        assertThat(fresh.get("activeCycleId").asText()).isNotEqualTo(oldCycle);
        assertThat(fresh.get("cycleNumber").asInt()).isEqualTo(2);
        assertThat(fresh.get("currentInnings").asInt()).isZero();
        assertThat(fresh.get("winner").isNull()).isTrue();
        assertThat(fresh.get("result").isNull()).isTrue();
        assertThat(fresh.get("target").isNull()).isTrue();
        JsonNode board = get("/api/matches/" + id + "/scoreboard", null).body();
        assertThat(board.get("runs").asInt()).isZero();
        assertThat(board.get("wickets").asInt()).isZero();
        assertThat(board.get("overs").asText()).isEqualTo("0.0");
        assertThat(get("/api/matches/" + id + "/scorecard", null).body().get("innings").asInt()).isZero();
        assertThat(get("/api/matches/" + id + "/balls?since=0", null).body().get("balls").size()).isZero();

        // history is kept: the old cycle, its result, its final scorecard and its deliveries
        JsonNode cycles = get("/api/matches/" + id + "/cycles", null).body().get("cycles");
        assertThat(cycles.size()).isEqualTo(2);
        long active = 0;
        for (JsonNode c : cycles) {
            if (c.get("active").asBoolean()) active++;
        }
        assertThat(active).isEqualTo(1);
        JsonNode detail = get("/api/matches/" + id + "/cycles/" + oldCycle, null).body();
        assertThat(detail.get("cycle").get("status").asText()).isEqualTo("COMPLETED");
        assertThat(detail.get("cycle").get("result").asText()).isEqualTo("India won by 120 runs");
        assertThat(detail.get("finalScorecard").size()).isEqualTo(2);
        assertThat(ballRepository.findByMatchCycleIdAndInningsOrderBySeqAsc(oldCycle, 1)).hasSize(120);

        // sequence numbers keep increasing across cycles
        MatchScript next = newScript().attach(id);
        next.start("Australia", "BAT");
        assertThat(next.legal(1).getSeq()).isEqualTo(oldMaxSeq + 1);

        // calling the restart again while a match is running changes nothing
        lifecycle.startNewCycle(id, MatchFormat.T20);
        assertThat(cycleRepository.findByMatchIdOrderByCycleNumberDesc(id, PageRequest.of(0, 10))).hasSize(2);
    }

    @Test
    void concurrentRestartsCreateExactlyOneNewActiveCycle() throws Exception {
        MatchScript m = newScript();
        String id = m.create(MatchFormat.T20);
        m.start("India", "BAT");
        lifecycle.abandonMatch(id, false);

        ExecutorService pool = Executors.newFixedThreadPool(4);
        CountDownLatch go = new CountDownLatch(1);
        List<Future<Object>> results = new ArrayList<>();
        for (int i = 0; i < 4; i++) {
            Callable<Object> task = () -> {
                go.await();
                return lifecycle.startNewCycle(id, MatchFormat.T20);
            };
            results.add(pool.submit(task));
        }
        go.countDown();
        for (Future<Object> f : results) {
            f.get();
        }
        pool.shutdown();

        List<MatchCycle> cycles = cycleRepository.findByMatchIdOrderByCycleNumberDesc(id, PageRequest.of(0, 10));
        assertThat(cycles).hasSize(2);
        assertThat(cycles.stream().filter(c -> Boolean.TRUE.equals(c.getActive()))).hasSize(1);
    }

    @Test
    void anAbandonedMatchIsArchivedWithItsStatus() throws Exception {
        MatchScript m = newScript();
        String id = m.create(MatchFormat.T20);
        m.start("India", "BAT");
        m.legalBalls(10, 1);
        String cycle = activeCycle(id);

        lifecycle.abandonMatch(id, false);

        assertThat(status(id)).isEqualTo("ABANDONED");
        JsonNode detail = get("/api/matches/" + id + "/cycles/" + cycle, null).body();
        assertThat(detail.get("cycle").get("status").asText()).isEqualTo("ABANDONED");
        assertThat(detail.get("finalScorecard").size()).isEqualTo(1);
        assertThatThrownBy(() -> m.legal(1)).isInstanceOf(ApiException.class);
    }
}