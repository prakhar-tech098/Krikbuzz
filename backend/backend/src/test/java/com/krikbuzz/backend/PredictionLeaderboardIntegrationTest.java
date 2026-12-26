package com.krikbuzz.backend;

import com.fasterxml.jackson.databind.JsonNode;
import com.krikbuzz.backend.match.MatchFormat;
import com.krikbuzz.backend.support.IntegrationTestBase;
import com.krikbuzz.backend.support.MatchScript;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class PredictionLeaderboardIntegrationTest extends IntegrationTestBase {

    private Resp predict(Fan fan, String matchId, int innings, int over, String bucket) throws Exception {
        return post("/api/matches/" + matchId + "/predictions", fan.token(),
                Map.of("innings", innings, "over", over, "bucket", bucket));
    }

    private JsonNode entry(String matchId, String name) throws Exception {
        for (JsonNode e : get("/api/matches/" + matchId + "/leaderboard", null).body().get("leaderboard")) {
            if (e.get("name").asText().equals(name)) {
                return e;
            }
        }
        throw new AssertionError("No leaderboard entry for " + name);
    }

    @Test
    void predictionsLockWhenTheOverStartsAndAreScoredAfterItEnds() throws Exception {
        MatchScript m = newScript();
        String id = m.create(MatchFormat.T20);
        m.start("India", "BAT");
        Fan alice = signupFan("alice");
        Fan bob = signupFan("bob");
        Fan carol = signupFan("carol");

        assertThat(predict(alice, id, 1, 0, "0-5").status()).isEqualTo(201);
        assertThat(predict(bob, id, 1, 0, "6-10").status()).isEqualTo(201);
        assertThat(predict(carol, id, 1, 0, "11+").status()).isEqualTo(201);
        assertThat(predict(alice, id, 1, 0, "6-10").status()).isEqualTo(409);      // one per fan per over

        m.legal(1);                                                                  // over 1 starts: locked
        Fan late = signupFan("late");
        Resp locked = predict(late, id, 1, 0, "0-5");
        assertThat(locked.status()).isEqualTo(409);
        assertThat(locked.body().get("message").asText()).contains("already started");
        assertThat(predict(late, id, 1, 1, "0-5").status()).isEqualTo(201);        // the next over is still open

        assertThat(get("/api/matches/" + id + "/leaderboard", null).body().get("leaderboard").size())
                .as("nothing is scored before the over ends")
                .isEqualTo(4);
        assertThat(entry(id, alice.name()).get("points").asInt()).isZero();

        m.legal(1);
        m.legal(1);
        m.legal(1);
        m.legal(0);
        m.legal(0);                                                                  // 4 runs: bucket 0-5

        JsonNode a = entry(id, alice.name());                                        // correct bucket: 10
        assertThat(a.get("points").asInt()).isEqualTo(10);
        assertThat(a.get("correctPredictions").asInt()).isEqualTo(1);
        assertThat(a.get("rank").asInt()).isEqualTo(1);
        JsonNode b = entry(id, bob.name());                                          // adjacent bucket: 3
        assertThat(b.get("points").asInt()).isEqualTo(3);
        assertThat(b.get("correctPredictions").asInt()).isZero();
        assertThat(b.get("rank").asInt()).isEqualTo(2);
        assertThat(entry(id, carol.name()).get("points").asInt()).isZero();          // two buckets away: 0

        JsonNode mine = get("/api/matches/" + id + "/predictions/my", alice.token()).body().get("predictions");
        assertThat(mine.size()).isEqualTo(1);
        assertThat(mine.get(0).get("status").asText()).isEqualTo("SCORED");
        assertThat(mine.get(0).get("points").asInt()).isEqualTo(10);
        JsonNode pending = get("/api/matches/" + id + "/predictions/my", late.token()).body().get("predictions");
        assertThat(pending.get(0).get("status").asText()).isEqualTo("PENDING");
    }

    @Test
    void wicketOrExtrasInAnOverCountTowardsTheBucket() throws Exception {
        MatchScript m = newScript();
        String id = m.create(MatchFormat.T20);
        m.start("India", "BAT");
        Fan fan = signupFan("extras");
        assertThat(predict(fan, id, 1, 0, "6-10").status()).isEqualTo(201);

        m.wide();                // 1 (extras count, wides are not legal balls)
        m.noBall(3);           // 4 (bat runs + the no-ball itself)
        m.legalBalls(5, 1);      // 10 in total after 5 legal balls: over not finished yet
        assertThat(entry(id, fan.name()).get("points").asInt()).isZero();
        m.legal(0);              // 6th legal ball: 10 runs -> 6-10 is correct

        assertThat(entry(id, fan.name()).get("points").asInt()).isEqualTo(10);
    }

    @Test
    void predictionsCloseWhenTheMatchIsOverAndInvalidBucketsAreRejected() throws Exception {
        MatchScript m = newScript();
        String id = m.create(MatchFormat.T20);
        m.start("India", "BAT");
        Fan fan = signupFan("closed");

        assertThat(predict(fan, id, 1, 3, "7-9").status()).isEqualTo(400);
        assertThat(predict(fan, id, 2, 0, "0-5").status()).isEqualTo(409);           // innings 2 is not open yet

        lifecycle.abandonMatch(id, false);
        Resp closed = predict(fan, id, 1, 5, "0-5");
        assertThat(closed.status()).isEqualTo(409);
        assertThat(closed.body().get("message").asText()).contains("closed");
    }

    @Test
    void aNewMatchCycleStartsWithAFreshLeaderboardAndEmptyPredictions() throws Exception {
        MatchScript m = newScript();
        String id = m.create(MatchFormat.T20);
        m.start("India", "BAT");
        Fan alice = signupFan("fresh");
        assertThat(predict(alice, id, 1, 0, "0-5").status()).isEqualTo(201);
        m.legalBalls(6, 0);                                                          // 0 runs: 0-5 is right
        assertThat(entry(id, alice.name()).get("points").asInt()).isEqualTo(10);

        lifecycle.abandonMatch(id, false);
        lifecycle.startNewCycle(id, MatchFormat.T20);

        assertThat(get("/api/matches/" + id + "/leaderboard", null).body().get("leaderboard").size()).isZero();
        assertThat(get("/api/matches/" + id + "/predictions/my", alice.token()).body().get("predictions").size())
                .isZero();
        assertThat(predict(alice, id, 1, 0, "0-5").status())                         // same slot, new match
                .as("the same innings/over may be predicted again in the new match").isEqualTo(201);
    }
}