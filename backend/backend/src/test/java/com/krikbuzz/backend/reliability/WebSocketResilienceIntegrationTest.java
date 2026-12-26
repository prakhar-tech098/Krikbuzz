package com.krikbuzz.backend.reliability;

import com.krikbuzz.backend.ball.Ball;
import com.krikbuzz.backend.match.MatchFormat;
import com.krikbuzz.backend.support.IntegrationTestBase;
import com.krikbuzz.backend.support.MatchScript;
import com.krikbuzz.backend.support.WsTestClient;
import com.krikbuzz.backend.support.WsTestClient.Frame;
import com.krikbuzz.backend.websocket.WebSocketSessionManager;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.WebSocket;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;

class WebSocketResilienceIntegrationTest extends IntegrationTestBase {

    @Autowired WebSocketSessionManager sessionManager;

    private List<String> signature(WsTestClient client) {
        return client.ofType("ball").stream()
                .map(f -> f.seq() + ":" + f.json().get("runs").asInt() + ":" + f.json().get("wicket").asBoolean()
                        + ":" + f.json().get("matchCycleId").asText())
                .toList();
    }

    @Test
    void fiveFansSeeIdenticalBallStreams() throws Exception {
        MatchScript m = newScript();
        String id = m.create(MatchFormat.T20);
        m.start("India", "BAT");
        List<WsTestClient> fans = new ArrayList<>();
        try {
            for (int i = 0; i < 5; i++) {
                fans.add(WsTestClient.connect(port, id, 0));
            }
            for (int i = 0; i < 25; i++) {
                if (i % 9 == 8) {
                    m.wicket("BOWLED", null);
                } else {
                    m.legal(i % 5);
                }
            }
            m.wide();
            for (WsTestClient fan : fans) {
                assertThat(fan.awaitCount("ball", 26, 5000)).isTrue();
            }
            List<String> reference = signature(fans.get(0));
            for (WsTestClient fan : fans) {
                assertThat(signature(fan)).isEqualTo(reference);
            }
        } finally {
            fans.forEach(WsTestClient::close);
        }
    }

    @Test
    void anAbruptlyDisconnectedFanIsRemovedAndNeverBlocksHealthyFans() throws Exception {
        MatchScript m = newScript();
        String id = m.create(MatchFormat.T20);
        m.start("India", "BAT");

        try (WsTestClient healthy = WsTestClient.connect(port, id, 0)) {
            WebSocket victim = HttpClient.newHttpClient().newWebSocketBuilder()
                    .buildAsync(URI.create("ws://localhost:" + port + "/ws?matchId=" + id + "&since=0"),
                            new WebSocket.Listener() { })
                    .get(5, TimeUnit.SECONDS);
            awaitTrue("both fans registered", 5000, () -> sessionManager.connectionCount(id) == 2);

            victim.abort();                                           // TCP dropped without a close handshake

            List<Double> latencies = new ArrayList<>();
            for (int i = 0; i < 25; i++) {
                long sent = System.nanoTime();
                Ball ball = m.legal(1);
                Frame frame = healthy.awaitFrame(f -> f.type().equals("ball") && f.seq() == ball.getSeq(), 2000);
                assertThat(frame).as("ball %d reaches the healthy fan", ball.getSeq()).isNotNull();
                latencies.add((frame.receivedNanos() - sent) / 1_000_000.0);
            }
            assertThat(latencies).allSatisfy(ms -> assertThat(ms).isLessThan(1000.0));
            awaitTrue("the dead session is removed", 10_000, () -> sessionManager.connectionCount(id) == 1);
        }
    }

    @Test
    void aFanReconnectingAfterTheNextMatchStartedGetsOnlyTheNewMatchInSequence() throws Exception {
        MatchScript m = newScript();
        String id = m.create(MatchFormat.T20);
        m.start("India", "BAT");
        String oldCycle = activeCycle(id);

        long lastOld;
        try (WsTestClient fan = WsTestClient.connect(port, id, 0)) {
            m.legalBalls(30, 1);
            assertThat(fan.awaitCount("ball", 30, 5000)).isTrue();
            lastOld = fan.ofType("ball").get(29).seq();
        }                                                             // the fan goes offline

        lifecycle.abandonMatch(id, false);
        lifecycle.startNewCycle(id, MatchFormat.T20);
        MatchScript next = newScript().attach(id);
        next.start("Australia", "BAT");
        List<Long> expected = new ArrayList<>();
        for (int i = 0; i < 5; i++) {
            expected.add(next.legal(2).getSeq());
        }
        String newCycle = activeCycle(id);
        assertThat(newCycle).isNotEqualTo(oldCycle);

        for (long since : new long[]{lastOld, lastOld - 20, 0}) {
            try (WsTestClient back = WsTestClient.connect(port, id, since)) {
                assertThat(back.awaitCount("ball", 5, 5000)).as("since=%d", since).isTrue();
                Thread.sleep(300);                                    // window for unexpected extra frames
                List<Long> seqs = back.ofType("ball").stream().map(Frame::seq).toList();
                assertThat(seqs).as("since=%d", since).containsExactlyElementsOf(expected);
                assertThat(seqs.get(0)).isEqualTo(lastOld + 1);       // sequence continues across cycles
                assertThat(back.ofType("ball")).allSatisfy(f ->
                        assertThat(f.json().get("matchCycleId").asText()).isEqualTo(newCycle));
            }
        }
    }

    @Test
    void aSinceBeyondTheServerIsClampedAndLiveBallsStillArrive() throws Exception {
        MatchScript m = newScript();
        String id = m.create(MatchFormat.T20);
        m.start("India", "BAT");
        m.legalBalls(3, 1);

        try (WsTestClient fan = WsTestClient.connect(port, id, 999_999_999L)) {
            Ball live = m.legal(4);
            Frame frame = fan.awaitFrame(f -> f.type().equals("ball") && f.seq() == live.getSeq(), 3000);
            assertThat(frame).isNotNull();
            assertThat(fan.ofType("ball")).as("nothing is replayed for a future since").hasSize(1);
        }
    }
}