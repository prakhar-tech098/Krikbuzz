package com.krikbuzz.backend.reliability;

import com.krikbuzz.backend.match.MatchFormat;
import com.krikbuzz.backend.simulator.BallSimulator;
import com.krikbuzz.backend.support.IntegrationTestBase;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Value;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class DatabaseResilienceIntegrationTest extends IntegrationTestBase {

    @Value("${spring.datasource.url}") String url;
    @Value("${spring.datasource.username}") String user;
    @Value("${spring.datasource.password}") String password;

    // Test queries use their own connection, so they are not affected by the pool being killed.
    private <T> T query(String sql, java.util.function.Function<ResultSet, T> mapper) throws Exception {
        try (Connection c = DriverManager.getConnection(url, user, password);
             Statement s = c.createStatement();
             ResultSet rs = s.executeQuery(sql)) {
            rs.next();
            return mapper.apply(rs);
        }
    }

    private int ballCount(String matchId) throws Exception {
        return query("select count(*) from balls where match_id = '" + matchId + "'", rs -> {
            try {
                return rs.getInt(1);
            } catch (Exception e) {
                throw new IllegalStateException(e);
            }
        });
    }

    private int killEveryOtherConnection() throws Exception {
        return query("select count(*) from (select pg_terminate_backend(pid) from pg_stat_activity "
                + "where datname = current_database() and pid <> pg_backend_pid()) t", rs -> {
            try {
                return rs.getInt(1);
            } catch (Exception e) {
                throw new IllegalStateException(e);
            }
        });
    }

    private boolean apiAnswers() {
        try {
            return get("/api/matches", null).status() == 200;
        } catch (Exception e) {
            return false;
        }
    }

    @Test
    void afterEveryDatabaseConnectionIsKilledTheApiAndTheSimulatorRecover() throws Exception {
        String id = newScript().create(MatchFormat.T20);
        BallSimulator sim = new BallSimulator(ballService, generator, matchService, lifecycle, true, id, "T20",
                "TURBO", 50, 100, 1, 300, 600, 8000);
        sim.start();
        try {
            awaitTrue("balls are flowing", 30_000, () -> ballCount(id) >= 10);
            int before = ballCount(id);

            int killed = killEveryOtherConnection();
            assertThat(killed).as("the test must really terminate pooled connections").isGreaterThan(0);

            awaitTrue("the API serves database-backed requests again", 30_000, this::apiAnswers);
            awaitTrue("the simulator keeps delivering after the outage", 60_000, () -> ballCount(id) >= before + 15);
        } finally {
            sim.stop();
        }

        List<Long> seqs = new ArrayList<>();
        try (Connection c = DriverManager.getConnection(url, user, password);
             Statement s = c.createStatement();
             ResultSet rs = s.executeQuery("select seq from balls where match_id = '" + id + "' order by seq")) {
            while (rs.next()) {
                seqs.add(rs.getLong(1));
            }
        }
        assertThat(seqs).doesNotHaveDuplicates();
        assertThat(seqs.get(seqs.size() - 1) - seqs.get(0) + 1).as("no lost or half-written ball").isEqualTo(seqs.size());

        int inconsistent = query("select count(*) from innings i where i.match_id = '" + id + "' and "
                + "i.total_runs <> coalesce((select sum(b.runs + b.extras) from balls b where b.match_cycle_id = i.match_cycle_id "
                + "and b.innings = i.innings_number), 0)", rs -> {
            try {
                return rs.getInt(1);
            } catch (Exception e) {
                throw new IllegalStateException(e);
            }
        });
        assertThat(inconsistent).isZero();
    }
}