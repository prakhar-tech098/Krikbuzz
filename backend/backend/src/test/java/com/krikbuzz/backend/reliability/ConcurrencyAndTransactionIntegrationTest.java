package com.krikbuzz.backend.reliability;

import com.fasterxml.jackson.databind.JsonNode;
import com.krikbuzz.backend.ball.Ball;
import com.krikbuzz.backend.ball.BallService.NewBall;
import com.krikbuzz.backend.exception.ResourceNotFoundException;
import com.krikbuzz.backend.match.Innings;
import com.krikbuzz.backend.match.InningsRepository;
import com.krikbuzz.backend.match.MatchFormat;
import com.krikbuzz.backend.prediction.Prediction;
import com.krikbuzz.backend.prediction.PredictionRepository;
import com.krikbuzz.backend.support.IntegrationTestBase;
import com.krikbuzz.backend.support.MatchScript;
import com.krikbuzz.backend.support.TestData;
import com.krikbuzz.backend.support.WsTestClient;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.PageRequest;
import org.springframework.jdbc.core.JdbcTemplate;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ConcurrencyAndTransactionIntegrationTest extends IntegrationTestBase {

    @Autowired InningsRepository inningsRepository;
    @Autowired PredictionRepository predictionRepository;
    @Autowired JdbcTemplate jdbc;

    /** Releases all tasks at the same instant. */
    private <T> List<T> concurrently(List<Callable<T>> tasks) throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(tasks.size());
        try {
            CountDownLatch ready = new CountDownLatch(tasks.size());
            CountDownLatch go = new CountDownLatch(1);
            List<Future<T>> futures = new ArrayList<>();
            for (Callable<T> task : tasks) {
                futures.add(pool.submit(() -> {
                    ready.countDown();
                    go.await();
                    return task.call();
                }));
            }
            ready.await();
            go.countDown();
            List<T> results = new ArrayList<>();
            for (Future<T> future : futures) {
                results.add(future.get(60, TimeUnit.SECONDS));
            }
            return results;
        } finally {
            pool.shutdownNow();
        }
    }

    private Map<String, Object> bet(int over) {
        return Map.of("innings", 1, "over", over, "bucket", "6-10");
    }

    @Test
    void tenIdenticalConcurrentPredictionsCreateExactlyOneRow() throws Exception {
        MatchScript m = newScript();
        String id = m.create(MatchFormat.T20);
        m.start("India", "BAT");
        Fan fan = signupFan("race");

        List<Callable<Integer>> tasks = new ArrayList<>();
        for (int i = 0; i < 10; i++) {
            tasks.add(() -> post("/api/matches/" + id + "/predictions", fan.token(), bet(2)).status());
        }
        List<Integer> statuses = concurrently(tasks);

        assertThat(statuses.stream().filter(s -> s == 201).count()).isEqualTo(1);
        assertThat(statuses.stream().filter(s -> s == 409).count()).isEqualTo(9);
        assertThat(predictionRepository.findByUser_IdAndMatchCycleIdOrderByInningsAscOverNumberAsc(
                fan.id(), activeCycle(id))).hasSize(1);
    }

    @Test
    void predictionsRacingWithTheFirstBallNeverSlipInAfterTheOverStarted() throws Exception {
        MatchScript m = newScript();
        String id = m.create(MatchFormat.T20);
        m.start("India", "BAT");
        List<Fan> fans = new ArrayList<>();
        for (int i = 0; i < 12; i++) {
            fans.add(signupFan("lock"));
        }

        List<Callable<Integer>> tasks = new ArrayList<>();
        for (Fan fan : fans) {
            tasks.add(() -> post("/api/matches/" + id + "/predictions", fan.token(), bet(0)).status());
        }
        tasks.add(() -> {
            m.legal(1);                      // the first delivery of over 1 happens at the same instant
            return 0;
        });
        List<Integer> results = concurrently(tasks);

        List<Integer> statuses = results.subList(0, fans.size());
        assertThat(statuses).allMatch(s -> s == 201 || s == 409);

        String cycle = activeCycle(id);
        Ball first = ballRepository.findByMatchCycleIdAndInningsOrderBySeqAsc(cycle, 1).get(0);
        long stored = 0;
        for (Fan fan : fans) {
            for (Prediction p : predictionRepository
                    .findByUser_IdAndMatchCycleIdOrderByInningsAscOverNumberAsc(fan.id(), cycle)) {
                stored++;
                assertThat(p.getCreatedAt()).as("an accepted prediction must predate the first ball")
                        .isBeforeOrEqualTo(first.getCreatedAt());
            }
        }
        assertThat(stored).isEqualTo(statuses.stream().filter(s -> s == 201).count());
    }

    @Test
    void fortyEightConcurrentDeliveriesKeepSequenceAndScoreConsistent() throws Exception {
        MatchScript m = newScript();
        String id = m.create(MatchFormat.T20);
        m.start("India", "BAT");

        List<Callable<Long>> tasks = new ArrayList<>();
        for (int i = 0; i < 48; i++) {
            int n = i;
            boolean wicket = n % 16 == 0;                              // three wickets: 0, 16, 32
            tasks.add(() -> ballService.recordBall(new NewBall(id, 1, n / 6, n % 6 + 1, wicket ? 0 : 1, 0,
                            null, wicket, wicket ? "BOWLED" : null, null, "R. Verma", "A. Hughes", "concurrent", true))
                    .getSeq());
        }
        List<Long> seqs = concurrently(tasks);

        assertThat(seqs).doesNotHaveDuplicates();
        assertThat(Collections.max(seqs) - Collections.min(seqs) + 1).isEqualTo(48);

        Innings innings = inningsRepository.findByMatchCycleIdAndInningsNumber(activeCycle(id), 1).orElseThrow();
        assertThat(innings.getTotalRuns()).isEqualTo(45);
        assertThat(innings.getLegalBalls()).isEqualTo(48);
        assertThat(innings.getWickets()).isEqualTo(3);

        JsonNode card = get("/api/matches/" + id + "/scorecard", null).body();
        assertThat(card.get("totalRuns").asInt()).isEqualTo(45);
        assertThat(card.get("wickets").asInt()).isEqualTo(3);
        assertThat(card.get("overs").asText()).isEqualTo("8.0");
    }

    @Test
    void aTransactionThatFailsAfterTheInsertLeavesNoBallNoSequenceGapAndNoBroadcast() throws Exception {
        MatchScript m = newScript();
        String id = m.create(MatchFormat.T20);
        m.start("India", "BAT");
        m.legal(1);
        m.legal(2);
        String cycle = activeCycle(id);
        long counterBefore = matchRepository.findById(id).orElseThrow().getSeqCounter();
        long lastBefore = lastSeq(id);

        try (WsTestClient fan = WsTestClient.connect(port, id, 0)) {
            assertThat(fan.awaitCount("ball", 2, 3000)).isTrue();

            // Without its innings row, the lifecycle step of recordBall throws AFTER the ball was inserted.
            inningsRepository.delete(inningsRepository.findByMatchCycleIdAndInningsNumber(cycle, 1).orElseThrow());
            try {
                assertThatThrownBy(() -> ballService.recordBall(
                        new NewBall(id, 1, 0, 3, 1, 0, null, false, null, null, "R. Verma", "A. Hughes", "probe", true)))
                        .isInstanceOf(ResourceNotFoundException.class);

                assertThat(ballRepository.findByMatchCycleIdAndInningsOrderBySeqAsc(cycle, 1)).hasSize(2);
                assertThat(matchRepository.findById(id).orElseThrow().getSeqCounter()).isEqualTo(counterBefore);
                assertThat(lastSeq(id)).isEqualTo(lastBefore);
                assertThat(fan.awaitFrame(f -> f.type().equals("ball") && f.seq() > lastBefore, 800))
                        .as("a rolled-back ball must never be broadcast").isNull();
            } finally {
                TestData.deleteMatch(jdbc, id);
            }
        }
    }

    @Test
    void chatRateLimitHoldsWhenTwelveRequestsArriveAtOnce() throws Exception {
        String id = newScript().create(MatchFormat.T20);
        Fan fan = signupFan("burst");

        List<Callable<Integer>> tasks = new ArrayList<>();
        for (int i = 0; i < 12; i++) {
            int n = i;
            tasks.add(() -> post("/api/matches/" + id + "/chat", fan.token(), Map.of("text", "burst " + n)).status());
        }
        List<Integer> statuses = concurrently(tasks);

        assertThat(statuses.stream().filter(s -> s == 201).count()).isEqualTo(5);
        assertThat(statuses.stream().filter(s -> s == 429).count()).isEqualTo(7);
        assertThat(chatRepository.findRecent(activeCycle(id), PageRequest.of(0, 50))).hasSize(5);
    }
}