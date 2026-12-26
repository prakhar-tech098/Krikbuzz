package com.krikbuzz.backend.reliability;

import com.fasterxml.jackson.databind.JsonNode;
import com.krikbuzz.backend.ball.Ball;
import com.krikbuzz.backend.match.Innings;
import com.krikbuzz.backend.match.InningsRepository;
import com.krikbuzz.backend.match.MatchCycle;
import com.krikbuzz.backend.match.MatchFormat;
import com.krikbuzz.backend.simulator.BallSimulator;
import com.krikbuzz.backend.support.IntegrationTestBase;
import com.krikbuzz.backend.support.MatchScript;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.PageRequest;
import org.springframework.jdbc.core.JdbcTemplate;

import java.time.LocalDateTime;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

/** Uses its own fast simulators on throw-away matches; the real 'simtest' simulator is only observed. */
class SimulatorReliabilityIntegrationTest extends IntegrationTestBase {

    @Autowired JdbcTemplate jdbc;
    @Autowired InningsRepository inningsRepository;

    private BallSimulator simulator(String matchId, long restartMinMs, long restartMaxMs, long leaseTtlMs) {
        return new BallSimulator(ballService, generator, matchService, lifecycle, true, matchId, "T20", "TURBO",
                50, 100, 1, restartMinMs, restartMaxMs, leaseTtlMs);
    }

    private int ballCount(String matchId) {
        return jdbc.queryForObject("select count(*) from balls where match_id = ?", Integer.class, matchId);
    }

    private String owner(String matchId) {
        return String.valueOf(matchRepository.findById(matchId).orElseThrow().getSimulatorOwner());
    }

    private void assertContiguousSequence(String matchId) {
        List<Long> seqs = jdbc.queryForList("select seq from balls where match_id = ? order by seq", Long.class, matchId);
        assertThat(seqs).isNotEmpty().doesNotHaveDuplicates();
        assertThat(seqs.get(seqs.size() - 1) - seqs.get(0) + 1).as("no gap in the sequence").isEqualTo(seqs.size());
    }

    private int awaitStable(String matchId) throws Exception {
        int last = -1;
        long stableSince = System.currentTimeMillis();
        long deadline = System.currentTimeMillis() + 10_000;
        while (System.currentTimeMillis() < deadline) {
            int now = ballCount(matchId);
            if (now != last) {
                last = now;
                stableSince = System.currentTimeMillis();
            } else if (System.currentTimeMillis() - stableSince >= 400) {
                return now;
            }
            Thread.sleep(50);
        }
        throw new AssertionError("ball count never stabilised after stop()");
    }

    @Test
    void theRealSimulatorStartedByItselfAndHoldsTheOnlyLease() throws Exception {
        JsonNode status = get("/api/admin/simulator", adminToken()).body();
        assertThat(status.get("enabled").asBoolean()).isTrue();
        assertThat(status.get("running").asBoolean()).isTrue();
        assertThat(status.get("matchId").asText()).isEqualTo(SIM_MATCH_ID);
        awaitTrue("the simulated match is being played", 60_000, () -> lastSeq(SIM_MATCH_ID) > 0);

        Set<String> owners = new HashSet<>();
        for (int i = 0; i < 20; i++) {                      // sampling, not synchronisation
            owners.add(owner(SIM_MATCH_ID));
            Thread.sleep(100);
        }
        assertThat(owners).hasSize(1).doesNotContain("null");
        assertThat(lifecycle.acquireSimulatorLease(SIM_MATCH_ID, "intruder", 5000)).isFalse();
    }

    @Test
    void twoSimulatorsOnTheSameMatchNeverDuplicateOrReorderBalls() throws Exception {
        String id = newScript().create(MatchFormat.T20);
        BallSimulator a = simulator(id, 300, 600, 8000);
        BallSimulator b = simulator(id, 300, 600, 8000);
        a.start();
        b.start();
        try {
            awaitTrue("balls are flowing", 30_000, () -> ballCount(id) >= 40);
            Set<String> owners = new HashSet<>();
            for (int i = 0; i < 10; i++) {
                owners.add(owner(id));
                Thread.sleep(100);
            }
            assertThat(owners).as("exactly one lease owner").hasSize(1);
        } finally {
            a.stop();
            b.stop();
        }
        assertContiguousSequence(id);
        assertThat(jdbc.queryForObject("select count(*) from match_cycles where match_id = ? and active", Integer.class, id))
                .isEqualTo(1);
    }

    @Test
    void aCrashedOwnersLeaseExpiresAndAnotherSimulatorTakesOver() throws Exception {
        String id = newScript().create(MatchFormat.T20);
        assertThat(lifecycle.acquireSimulatorLease(id, "crashed-instance", 1500)).isTrue();   // never released
        LocalDateTime leaseUntil = matchRepository.findById(id).orElseThrow().getSimulatorLeaseUntil();

        BallSimulator survivor = simulator(id, 300, 600, 8000);
        survivor.start();
        try {
            awaitTrue("the survivor delivers after the lease expired", 30_000, () -> ballCount(id) >= 5);
            LocalDateTime firstBall = jdbc.queryForObject(
                    "select min(created_at) from balls where match_id = ?", LocalDateTime.class, id);
            assertThat(firstBall).as("it must wait for the lease to expire, not run alongside the owner")
                    .isAfterOrEqualTo(leaseUntil.minusNanos(50_000_000));
            assertThat(owner(id)).isNotEqualTo("crashed-instance");
        } finally {
            survivor.stop();
        }
        assertContiguousSequence(id);
    }

    @Test
    void theSimulatorKeepsPlayingAcrossConsecutiveMatchCycles() throws Exception {
        String id = newScript().create(MatchFormat.T20);
        BallSimulator sim = simulator(id, 300, 600, 8000);
        sim.start();
        try {
            awaitTrue("three consecutive match cycles", 180_000,
                    () -> matchJson(id).path("cycleNumber").asLong() >= 3);
        } finally {
            sim.stop();
        }

        List<MatchCycle> cycles = cycleRepository.findByMatchIdOrderByCycleNumberDesc(id, PageRequest.of(0, 10));
        assertThat(cycles).extracting(MatchCycle::getCycleNumber).doesNotHaveDuplicates();
        assertThat(cycles.stream().filter(c -> Boolean.TRUE.equals(c.getActive()))).hasSize(1);

        for (MatchCycle cycle : cycles) {
            if (Boolean.TRUE.equals(cycle.getActive())) {
                continue;                                              // the match that is being played right now
            }
            assertThat(cycle.getStatus()).isEqualTo("COMPLETED");
            assertThat(cycle.getResult()).isNotBlank();
            assertThat(cycle.getFinalScorecard()).isNotBlank();
            List<Innings> innings = inningsRepository.findByMatchCycleIdOrderByInningsNumberAsc(cycle.getId());
            assertThat(innings).as("T20 never has a third innings").hasSize(2);
            for (Innings i : innings) {
                List<Ball> balls = ballRepository.findByMatchCycleIdAndInningsOrderBySeqAsc(
                        cycle.getId(), i.getInningsNumber());
                assertThat(i.getLegalBalls()).isLessThanOrEqualTo(120);
                assertThat(i.getWickets()).isLessThanOrEqualTo(10);
                assertThat(i.getTotalRuns()).isEqualTo(balls.stream().mapToInt(b -> b.getRuns() + b.getExtras()).sum());
                assertThat(balls.get(balls.size() - 1).getCreatedAt())
                        .as("no delivery after completion").isBeforeOrEqualTo(cycle.getCompletedAt());
            }
        }
        assertContiguousSequence(id);
    }

    @Test
    void stoppingTheSimulatorStopsDeliveriesAndReleasesTheLease() throws Exception {
        String id = newScript().create(MatchFormat.T20);
        BallSimulator sim = simulator(id, 300, 600, 8000);
        sim.start();
        awaitTrue("balls are flowing", 30_000, () -> ballCount(id) >= 5);
        sim.stop();

        int stable = awaitStable(id);
        Thread.sleep(700);                                   // observation window for a negative assertion
        assertThat(ballCount(id)).isEqualTo(stable);
        assertThat(lifecycle.acquireSimulatorLease(id, "next-instance", 5000)).isTrue();
    }

    @Test
    void aSimulatorRestartedAfterANormalStopContinuesWithoutDuplicates() throws Exception {
        MatchScript m = newScript();
        String id = m.create(MatchFormat.T20);
        BallSimulator first = simulator(id, 300, 600, 8000);
        first.start();
        awaitTrue("first run", 30_000, () -> ballCount(id) >= 10);
        first.stop();
        int afterFirst = awaitStable(id);

        BallSimulator second = simulator(id, 300, 600, 8000);
        second.start();
        try {
            awaitTrue("second run continues", 30_000, () -> ballCount(id) >= afterFirst + 10);
        } finally {
            second.stop();
        }
        assertContiguousSequence(id);
    }
}