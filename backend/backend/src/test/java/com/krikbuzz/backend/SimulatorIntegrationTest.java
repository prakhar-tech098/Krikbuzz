package com.krikbuzz.backend;

import com.fasterxml.jackson.databind.JsonNode;
import com.krikbuzz.backend.ball.Ball;
import com.krikbuzz.backend.match.MatchFormat;
import com.krikbuzz.backend.simulator.BallSimulator;
import com.krikbuzz.backend.support.IntegrationTestBase;
import com.krikbuzz.backend.support.MatchScript;
import com.krikbuzz.backend.support.WsTestClient;
import com.krikbuzz.backend.support.WsTestClient.Frame;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestMethodOrder;
import org.springframework.data.domain.PageRequest;

import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Runs against the REAL simulator, restricted by test configuration to the 'simtest' match, so the demo match
 * and the other tests are never touched. Takes about a minute.
 */
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class SimulatorIntegrationTest extends IntegrationTestBase {

    private BallSimulator fastSimulator(String matchId) {
        return new BallSimulator(ballService, generator, matchService, lifecycle, true, matchId, "T20", "TURBO",
                50, 100, 1, 2000, 5000, 8000);
    }

    /** over/ball numbering must follow legal deliveries only (wides and no-balls do not advance the over). */
    private void assertOverNumbering(List<JsonNode> balls) {
        int legal = 0;
        for (JsonNode b : balls) {
            assertThat(b.get("over").asInt()).as("over of seq %d", b.get("seq").asLong()).isEqualTo(legal / 6);
            assertThat(b.get("ball").asInt()).as("ball of seq %d", b.get("seq").asLong()).isEqualTo(legal % 6 + 1);
            if (b.get("legalDelivery").asBoolean()) {
                legal++;
            }
        }
    }

    @Test
    @Order(1)
    void theDemoMatchKeepsItsPublicId() throws Exception {
        JsonNode matches = get("/api/matches", null).body();
        List<String> ids = new ArrayList<>();
        matches.forEach(m -> ids.add(m.get("id").asText()));
        assertThat(ids).contains("demo");
        assertThat(get("/api/matches/demo", null).status()).isEqualTo(200);
        assertThat(matchJson("demo").get("id").asText()).isEqualTo("demo");
    }

    @Test
    @Order(2)
    void theSimulatorDeliversAtLeastOneBallEveryThreeSeconds() throws Exception {
        awaitTrue("simulated match LIVE", 60_000, () -> "LIVE".equals(status(SIM_MATCH_ID)));
        long since = lastSeq(SIM_MATCH_ID);

        try (WsTestClient fan = WsTestClient.connect(port, SIM_MATCH_ID, since)) {
            Thread.sleep(16_000);

            List<Frame> balls = fan.ofType("ball");
            assertThat(balls.size()).as("balls in 16 s").isGreaterThanOrEqualTo(5);
            for (int i = 1; i < balls.size(); i++) {
                assertThat(balls.get(i).seq()).isEqualTo(balls.get(i - 1).seq() + 1);
                long gapMs = (balls.get(i).receivedNanos() - balls.get(i - 1).receivedNanos()) / 1_000_000;
                if (gapMs > 3000) {
                    // a longer pause is only acceptable across an innings break or a restart
                    Frame previous = balls.get(i - 1);
                    Frame current = balls.get(i);
                    boolean lifecycleEvent = fan.ofType("matchState").stream().anyMatch(f ->
                            f.receivedNanos() > previous.receivedNanos() && f.receivedNanos() < current.receivedNanos());
                    assertThat(lifecycleEvent).as("gap of %d ms without a lifecycle event", gapMs).isTrue();
                }
            }
        }
    }

    @Test
    @Order(3)
    void theLiveScorecardEqualsTheStoredDeliveriesAndSequenceNumbersAreConsecutive() throws Exception {
        awaitTrue("simulated match LIVE", 60_000, () -> "LIVE".equals(status(SIM_MATCH_ID)));
        awaitTrue("some balls", 30_000, () -> lastSeq(SIM_MATCH_ID) >= 8);

        for (int attempt = 0; attempt < 3; attempt++) {
            JsonNode card = get("/api/matches/" + SIM_MATCH_ID + "/scorecard", null).body();
            JsonNode all = get("/api/matches/" + SIM_MATCH_ID + "/balls?since=0", null).body().get("balls");
            if (all.isEmpty() || !all.get(0).get("matchCycleId").asText().equals(card.get("matchCycleId").asText())) {
                continue;                                                            // the match restarted in between
            }

            List<JsonNode> balls = new ArrayList<>();
            all.forEach(balls::add);
            for (int i = 1; i < balls.size(); i++) {
                assertThat(balls.get(i).get("seq").asLong()).isEqualTo(balls.get(i - 1).get("seq").asLong() + 1);
            }

            int innings = card.get("innings").asInt();
            long snapshotSeq = card.get("lastSeq").asLong();
            List<JsonNode> inningsBalls = balls.stream()
                    .filter(b -> b.get("innings").asInt() == innings && b.get("seq").asLong() <= snapshotSeq).toList();
            assertOverNumbering(inningsBalls);

            int runs = 0, extras = 0, wickets = 0, legal = 0;
            for (JsonNode b : inningsBalls) {
                runs += b.get("runs").asInt() + b.get("extras").asInt();
                extras += b.get("extras").asInt();
                wickets += b.get("wicket").asBoolean() ? 1 : 0;
                legal += b.get("legalDelivery").asBoolean() ? 1 : 0;
            }
            assertThat(card.get("totalRuns").asInt()).isEqualTo(runs);
            assertThat(card.get("extras").asInt()).isEqualTo(extras);
            assertThat(card.get("wickets").asInt()).isEqualTo(wickets);
            assertThat(card.get("legalBalls").asInt()).isEqualTo(legal);
            assertThat(card.get("overs").asText()).isEqualTo((legal / 6) + "." + (legal % 6));
            assertThat(legal).isLessThanOrEqualTo(120);
            assertThat(wickets).isLessThanOrEqualTo(10);
            return;
        }
        throw new AssertionError("The simulated match kept restarting; could not take a consistent snapshot");
    }

    @Test
    @Order(4)
    void aFinishedMatchRestartsWithinTwoToFiveSecondsAsOneNewActiveCycle() throws Exception {
        awaitTrue("simulated match LIVE", 60_000, () -> "LIVE".equals(status(SIM_MATCH_ID)));
        String oldCycle = activeCycle(SIM_MATCH_ID);

        long finishedAt = System.nanoTime();
        lifecycle.abandonMatch(SIM_MATCH_ID, false);                                 // the match ends now
        awaitTrue("new match cycle", 15_000, () -> !oldCycle.equals(activeCycle(SIM_MATCH_ID)));
        long elapsedMs = (System.nanoTime() - finishedAt) / 1_000_000;

        // 2-5 s restart delay, plus up to ~0.8 s of polling/tick granularity
        assertThat(elapsedMs).as("restart delay").isBetween(1900L, 5800L);

        JsonNode cycles = get("/api/matches/" + SIM_MATCH_ID + "/cycles", null).body().get("cycles");
        long active = 0;
        for (JsonNode c : cycles) {
            if (c.get("active").asBoolean()) active++;
        }
        assertThat(active).as("exactly one active cycle").isEqualTo(1);
        JsonNode old = get("/api/matches/" + SIM_MATCH_ID + "/cycles/" + oldCycle, null).body();
        assertThat(old.get("cycle").get("status").asText()).isEqualTo("ABANDONED");
        assertThat(old.get("cycle").get("active").asBoolean()).isFalse();

        awaitTrue("new match LIVE after the toss", 15_000, () -> "LIVE".equals(status(SIM_MATCH_ID)));
        String newCycle = activeCycle(SIM_MATCH_ID);
        JsonNode recent = get("/api/matches/" + SIM_MATCH_ID + "/balls?last=5", null).body().get("balls");
        recent.forEach(b -> assertThat(b.get("matchCycleId").asText()).isEqualTo(newCycle));
    }

    @Test
    @Order(5)
    void theSimulatorRecoversAnInProgressMatchAfterAnApplicationRestart() throws Exception {
        MatchScript m = newScript();
        String id = m.create(MatchFormat.T20);
        m.start("India", "BAT");
        m.legalBalls(7, 1);                                                          // state before the "crash"

        BallSimulator restarted = fastSimulator(id);                                 // a new JVM would do the same
        restarted.start();
        try {
            awaitTrue("simulator continues the innings", 15_000, () -> ballService.getInningsBalls(id, 1).size() >= 15);
        } finally {
            restarted.stop();
        }

        List<Ball> balls = ballService.getInningsBalls(id, 1);
        for (int i = 1; i < balls.size(); i++) {
            assertThat(balls.get(i).getSeq()).isEqualTo(balls.get(i - 1).getSeq() + 1);   // no gap, no duplicate
        }
        assertThat(balls.subList(0, 7)).allSatisfy(b -> assertThat(b.getCommentary()).isEqualTo("scripted"));
        assertThat(balls.get(7).getCommentary()).isNotEqualTo("scripted");
        List<JsonNode> asJson = new ArrayList<>();
        get("/api/matches/" + id + "/balls?since=0", null).body().get("balls").forEach(asJson::add);
        assertOverNumbering(asJson);                                                 // numbering continued correctly
    }

    @Test
    @Order(6)
    void onlyOneSimulatorInstanceCanDriveAMatch() throws Exception {
        MatchScript m = newScript();
        String id = m.create(MatchFormat.T20);
        m.start("India", "BAT");

        BallSimulator first = fastSimulator(id);
        first.start();
        try {
            awaitTrue("first simulator delivering", 10_000, () -> ballService.getInningsBalls(id, 1).size() >= 3);
            assertThat(lifecycle.acquireSimulatorLease(id, "another-instance", 8000))
                    .as("a second simulator must not get the lease").isFalse();
        } finally {
            first.stop();                                                            // releases the lease
        }
        assertThat(lifecycle.acquireSimulatorLease(id, "another-instance", 8000)).isTrue();
    }

    @Test
    @Order(7)
    void aMatchThatFinishedWhileTheApplicationWasDownRestartsAfterStartup() throws Exception {
        MatchScript m = newScript();
        String id = m.create(MatchFormat.T20);
        m.start("India", "BAT");
        m.legalBalls(120, 1);
        m.nextInnings();
        m.legalBalls(120, 0);
        assertThat(status(id)).isEqualTo("COMPLETED");

        BallSimulator restarted = fastSimulator(id);
        restarted.start();
        try {
            awaitTrue("a new match cycle", 10_000, () -> matchJson(id).get("cycleNumber").asLong() == 2);
            awaitTrue("the new match is LIVE", 10_000, () -> "LIVE".equals(status(id)));
        } finally {
            restarted.stop();
        }
        assertThat(cycleRepository.findByMatchIdOrderByCycleNumberDesc(id, PageRequest.of(0, 10))).hasSize(2);
        assertThat(cycleRepository.findByMatchIdAndActiveTrue(id)).isPresent();
    }
}