package com.krikbuzz.backend;

import com.fasterxml.jackson.databind.JsonNode;
import com.krikbuzz.backend.ball.Ball;
import com.krikbuzz.backend.match.MatchFormat;
import com.krikbuzz.backend.support.IntegrationTestBase;
import com.krikbuzz.backend.support.MatchScript;
import com.krikbuzz.backend.support.WsTestClient;
import com.krikbuzz.backend.support.WsTestClient.Frame;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class WebSocketIntegrationTest extends IntegrationTestBase {

    private List<Long> ballSeqs(WsTestClient client) {
        return client.ofType("ball").stream().map(Frame::seq).toList();
    }

    @Test
    void everyBallReachesEveryFanInOrderWithinOneSecond() throws Exception {
        MatchScript m = newScript();
        String id = m.create(MatchFormat.T20);
        m.start("India", "BAT");
        String cycle = activeCycle(id);

        try (WsTestClient fan1 = WsTestClient.connect(port, id, 0);
             WsTestClient fan2 = WsTestClient.connect(port, id, 0);
             WsTestClient fan3 = WsTestClient.connect(port, id, 0)) {
            awaitTrue("fans registered", 3000, () -> sessionManager.connectionCount(id) == 3);
            List<Double> latenciesMs = new ArrayList<>();
            for (int i = 0; i < 12; i++) {
                long sentAt = System.nanoTime();
                Ball ball = m.legal(i % 4);
                for (WsTestClient fan : List.of(fan1, fan2, fan3)) {
                    Frame frame = fan.awaitFrame(f -> f.type().equals("ball") && f.seq() == ball.getSeq(), 2000);
                    assertThat(frame).as("ball %d delivered", ball.getSeq()).isNotNull();
                    latenciesMs.add((frame.receivedNanos() - sentAt) / 1_000_000.0);
                    assertThat(frame.json().get("matchCycleId").asText()).isEqualTo(cycle);
                    assertThat(frame.json().get("createdAtMs").asLong()).isPositive();
                }
            }
            assertThat(latenciesMs).allSatisfy(ms -> assertThat(ms).isLessThan(1000.0));

            for (WsTestClient fan : List.of(fan1, fan2, fan3)) {
                List<Long> seqs = ballSeqs(fan);
                assertThat(seqs).hasSize(12).doesNotHaveDuplicates().isSorted();
                for (int i = 1; i < seqs.size(); i++) {
                    assertThat(seqs.get(i)).isEqualTo(seqs.get(i - 1) + 1);
                }
            }
        }
    }

    @Test
    void reconnectWithSinceReplaysEveryMissedBallInOrderWithoutDuplicates() throws Exception {
        MatchScript m = newScript();
        String id = m.create(MatchFormat.T20);
        m.start("India", "BAT");

        long lastSeen;
        try (WsTestClient first = WsTestClient.connect(port, id, 0)) {
            for (int i = 0; i < 3; i++) {
                m.legal(1);
            }
            assertThat(first.awaitCount("ball", 3, 3000)).isTrue();
            lastSeen = ballSeqs(first).get(2);
        }                                                                            // the fan goes offline

        List<Long> missed = new ArrayList<>();
        for (int i = 0; i < 4; i++) {
            missed.add(m.legal(2).getSeq());
        }

        try (WsTestClient back = WsTestClient.connect(port, id, lastSeen)) {
            assertThat(back.awaitCount("ball", 4, 3000)).isTrue();
            long liveSeq = m.legal(1).getSeq();                                      // then live balls continue
            assertThat(back.awaitCount("ball", 5, 3000)).isTrue();

            List<Long> expected = new ArrayList<>(missed);
            expected.add(liveSeq);
            assertThat(ballSeqs(back)).containsExactlyElementsOf(expected);          // in order, nothing twice
            assertThat(ballSeqs(back)).allSatisfy(seq -> assertThat(seq).isGreaterThan(lastSeen));
        }
    }

    @Test
    void aFanReceivesOnlyTheBallsOfTheMatchItJoined() throws Exception {
        MatchScript a = newScript();
        String matchA = a.create(MatchFormat.T20);
        a.start("India", "BAT");
        MatchScript b = newScript();
        String matchB = b.create(MatchFormat.T20);
        b.start("India", "BAT");

        try (WsTestClient inB = WsTestClient.connect(port, matchB, 0)) {
            awaitTrue("fan in matchB registered", 3000, () -> sessionManager.connectionCount(matchB) == 1);
            for (int i = 0; i < 3; i++) {
                a.legal(1);
            }
            for (int i = 0; i < 2; i++) {
                b.legal(1);
            }
            assertThat(inB.awaitCount("ball", 2, 3000)).isTrue();
            Thread.sleep(800);

            assertThat(inB.ofType("ball")).hasSize(2);
            assertThat(inB.ofType("ball")).allSatisfy(f ->
                    assertThat(f.json().get("matchCycleId").asText()).isEqualTo(activeCycle(matchB)));
        }
    }

    @Test
    void completionAndNewMatchEventsCarryTheCycleAndOldBallsNeverReachTheNewCycle() throws Exception {
        MatchScript m = newScript();
        String id = m.create(MatchFormat.T20);
        m.start("India", "BAT");
        String cycle1 = activeCycle(id);

        try (WsTestClient fan = WsTestClient.connect(port, id, 0)) {
            awaitTrue("fan registered", 3000, () -> sessionManager.connectionCount(id) == 1);
            m.legalBalls(120, 1);
            m.nextInnings();
            m.legalBalls(120, 0);

            Frame completed = fan.awaitFrame(f -> f.type().equals("match_completed"), 10_000);
            assertThat(completed).isNotNull();
            assertThat(completed.json().get("matchCycleId").asText()).isEqualTo(cycle1);
            assertThat(completed.json().get("winner").asText()).isEqualTo("India");
            assertThat(completed.json().get("result").asText()).isEqualTo("India won by 120 runs");
            assertThat(fan.awaitCount("ball", 240, 10_000)).isTrue();
            long lastOldSeq = ballSeqs(fan).get(239);

            lifecycle.startNewCycle(id, MatchFormat.T20);
            Frame fresh = fan.awaitFrame(f -> f.type().equals("new_match"), 5000);
            assertThat(fresh).isNotNull();
            String cycle2 = fresh.json().get("matchCycleId").asText();
            assertThat(cycle2).isNotEqualTo(cycle1);
            assertThat(fresh.json().get("cycleNumber").asLong()).isEqualTo(2);

            MatchScript next = newScript().attach(id);
            next.start("Australia", "BAT");
            next.legal(1);
            next.legal(2);
            assertThat(fan.awaitCount("ball", 242, 5000)).isTrue();

            List<Frame> frames = fan.frames();
            int newMatchIndex = frames.indexOf(fresh);
            List<Frame> afterNewMatch = frames.subList(newMatchIndex + 1, frames.size()).stream()
                    .filter(f -> f.type().equals("ball")).toList();
            assertThat(afterNewMatch).hasSize(2);
            assertThat(afterNewMatch).allSatisfy(f -> {
                assertThat(f.json().get("matchCycleId").asText()).isEqualTo(cycle2);
                assertThat(f.seq()).isGreaterThan(lastOldSeq);                       // seq keeps increasing
            });
            assertThat(afterNewMatch.get(0).seq()).isEqualTo(lastOldSeq + 1);

            // a fan joining now (even asking for everything) only gets the new match's balls
            try (WsTestClient late = WsTestClient.connect(port, id, 0)) {
                assertThat(late.awaitCount("ball", 2, 3000)).isTrue();
                Thread.sleep(500);
                assertThat(late.ofType("ball")).hasSize(2);
                assertThat(late.ofType("ball")).allSatisfy(f ->
                        assertThat(f.json().get("matchCycleId").asText()).isEqualTo(cycle2));
            }
        }
    }

    @Test
    void aiCommentaryFollowsTheBallWithoutDelayingIt() throws Exception {
        MatchScript m = newScript();
        String id = m.create(MatchFormat.T20);
        m.start("India", "BAT");

        try (WsTestClient fan = WsTestClient.connect(port, id, 0)) {
            awaitTrue("fan registered", 3000, () -> sessionManager.connectionCount(id) == 1);
            long sentAt = System.nanoTime();
            Ball ball = m.legal(4);

            Frame ballFrame = fan.awaitFrame(f -> f.type().equals("ball") && f.seq() == ball.getSeq(), 2000);
            assertThat(ballFrame).isNotNull();
            assertThat((ballFrame.receivedNanos() - sentAt) / 1_000_000.0).isLessThan(1000.0);

            // Gemini is not configured in tests, so the deterministic fallback commentary is used
            Frame commentary = fan.awaitFrame(f -> f.type().equals("commentary") && f.seq() == ball.getSeq(), 8000);
            assertThat(commentary).isNotNull();
            assertThat(commentary.json().get("aiCommentary").asText()).isNotBlank();
            assertThat(fan.frames().indexOf(ballFrame)).isLessThan(fan.frames().indexOf(commentary));

            awaitTrue("commentary stored", 5000, () -> {
                JsonNode balls = get("/api/matches/" + id + "/balls?since=0", null).body().get("balls");
                return !balls.get(0).get("aiCommentary").isNull();
            });
        }
    }
}