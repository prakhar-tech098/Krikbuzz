package com.krikbuzz.backend.reliability;

import com.krikbuzz.backend.ball.Ball;
import com.krikbuzz.backend.config.SchemaMigrator;
import com.krikbuzz.backend.entity.Match;
import com.krikbuzz.backend.match.Innings;
import com.krikbuzz.backend.match.InningsRepository;
import com.krikbuzz.backend.match.MatchCycle;
import com.krikbuzz.backend.match.MatchFormat;
import com.krikbuzz.backend.support.IntegrationTestBase;
import com.krikbuzz.backend.support.MatchScript;
import com.krikbuzz.backend.support.TestData;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.PageRequest;
import org.springframework.jdbc.core.JdbcTemplate;

import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class DatabaseIntegrityIntegrationTest extends IntegrationTestBase {

    @Autowired JdbcTemplate jdbc;
    @Autowired InningsRepository inningsRepository;
    @Autowired SchemaMigrator schemaMigrator;

    private int count(String sql, Object... args) {
        return jdbc.queryForObject(sql, Integer.class, args);
    }

    private Ball legacyBall(String matchId, long seq, int innings, int runs) {
        return Ball.builder().matchId(matchId).matchCycleId(null).seq(seq).innings(innings).overNumber(0)
                .ballNumber(1).runs(runs).extras(0).wicket(false).batsman("R. Verma").bowler("A. Hughes")
                .commentary("legacy").legalDelivery(true).build();
    }

    // ---------------- whole-database audits (each is ONE statement = one consistent snapshot) ----------------

    @Test
    void auditsOverTheWholeDatabaseFindNothingWrong() throws Exception {
        MatchScript m = newScript();                           // seed: a full match, a restart, a prediction, chat
        String id = m.create(MatchFormat.T20);
        m.start("India", "BAT");
        Fan fan = signupFan("audit");
        post("/api/matches/" + id + "/predictions", fan.token(), Map.of("innings", 1, "over", 0, "bucket", "0-5"));
        m.legalBalls(120, 1);
        m.nextInnings();
        m.legalBalls(120, 0);
        post("/api/matches/" + id + "/chat", fan.token(), Map.of("text", "audit"));
        lifecycle.startNewCycle(id, MatchFormat.T20);

        Map<String, String> audits = new LinkedHashMap<>();
        audits.put("balls without an innings row",
                "select count(*) from balls b left join innings i on i.match_cycle_id = b.match_cycle_id "
                        + "and i.innings_number = b.innings where i.id is null");
        audits.put("balls without a cycle", "select count(*) from balls where match_cycle_id is null");
        audits.put("innings totals that disagree with their balls",
                "select count(*) from innings i where "
                        + "i.total_runs <> coalesce((select sum(b.runs + b.extras) from balls b where b.match_cycle_id = i.match_cycle_id and b.innings = i.innings_number), 0) "
                        + "or i.extras <> coalesce((select sum(b.extras) from balls b where b.match_cycle_id = i.match_cycle_id and b.innings = i.innings_number), 0) "
                        + "or i.legal_balls <> coalesce((select count(*) from balls b where b.match_cycle_id = i.match_cycle_id and b.innings = i.innings_number and b.legal_delivery), 0) "
                        + "or i.wickets <> coalesce((select count(*) from balls b where b.match_cycle_id = i.match_cycle_id and b.innings = i.innings_number and b.wicket), 0)");
        audits.put("duplicate (match, seq)",
                "select count(*) from (select match_id, seq from balls group by match_id, seq having count(*) > 1) d");
        audits.put("matches whose sequence has a gap",
                "select count(*) from (select match_id from balls group by match_id "
                        + "having max(seq) - min(seq) + 1 <> count(*)) g");
        audits.put("matches with a cycle but not exactly one active cycle",
                "select count(*) from (select match_id from match_cycles group by match_id "
                        + "having count(*) filter (where active) <> 1) c");
        audits.put("matches pointing at a missing or inactive cycle",
                "select count(*) from matches m where m.active_cycle_id is not null and not exists "
                        + "(select 1 from match_cycles c where c.id = m.active_cycle_id and c.active)");
        audits.put("predictions of an unknown cycle",
                "select count(*) from predictions p where p.match_cycle_id is not null and not exists "
                        + "(select 1 from match_cycles c where c.id = p.match_cycle_id)");
        audits.put("chat of an unknown cycle",
                "select count(*) from chat_messages c where c.match_cycle_id is not null and not exists "
                        + "(select 1 from match_cycles mc where mc.id = c.match_cycle_id)");
        audits.put("innings with more than 120 legal balls or 10 wickets (T20/ODI limits aside from Test)",
                "select count(*) from innings i join match_cycles c on c.id = i.match_cycle_id "
                        + "where c.format = 'T20' and (i.legal_balls > 120 or i.wickets > 10)");

        audits.forEach((name, sql) -> assertThat(count(sql)).as(name).isZero());
    }

    // ---------------- constraints ----------------

    @Test
    void aSecondActiveCycleIsRejectedByTheDatabase() {
        String id = newScript().create(MatchFormat.T20);
        assertThatThrownBy(() -> jdbc.update(
                "insert into match_cycles (id, match_id, cycle_number, active, teama, teamb, status, created_at) "
                        + "values (?, ?, 999, true, 'India', 'Australia', 'UPCOMING', now())",
                UUID.randomUUID().toString(), id))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("uk_match_cycles_one_active");
    }

    @Test
    void aDuplicateSequenceNumberIsRejectedByTheDatabase() {
        MatchScript m = newScript();
        String id = m.create(MatchFormat.T20);
        m.start("India", "BAT");
        Ball ball = m.legal(1);
        assertThatThrownBy(() -> jdbc.update(
                "insert into balls (match_id, match_cycle_id, seq, innings, over_number, ball_number, runs, extras, "
                        + "wicket, batsman, bowler, commentary, legal_delivery, created_at) "
                        + "select match_id, match_cycle_id, seq, innings, over_number, ball_number, runs, extras, "
                        + "wicket, batsman, bowler, commentary, legal_delivery, created_at "
                        + "from balls where match_id = ? and seq = ?", id, ball.getSeq()))
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    void aDuplicatePredictionRowIsRejectedEvenWithoutTheServiceCheck() throws Exception {
        MatchScript m = newScript();
        String id = m.create(MatchFormat.T20);
        m.start("India", "BAT");
        Fan fan = signupFan("dbdup");
        assertThat(post("/api/matches/" + id + "/predictions", fan.token(),
                Map.of("innings", 1, "over", 1, "bucket", "0-5")).status()).isEqualTo(201);
        Long predictionId = jdbc.queryForObject("select id from predictions where user_id = ?", Long.class, fan.id());

        assertThatThrownBy(() -> jdbc.update(
                "insert into predictions (user_id, match_id, match_cycle_id, innings, over_number, bucket, points, status, created_at) "
                        + "select user_id, match_id, match_cycle_id, innings, over_number, bucket, points, status, created_at "
                        + "from predictions where id = ?", predictionId))
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    void aUserWhoHasPredictionsCannotBeDeletedOutFromUnderThem() throws Exception {
        MatchScript m = newScript();
        String id = m.create(MatchFormat.T20);
        m.start("India", "BAT");
        Fan fan = signupFan("fk");
        post("/api/matches/" + id + "/predictions", fan.token(), Map.of("innings", 1, "over", 1, "bucket", "0-5"));

        assertThatThrownBy(() -> jdbc.update("delete from users where id = ?", fan.id()))
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    // ---------------- schema upgrade compatibility ----------------

    @Test
    void theSchemaMigratorIsIdempotentAndKeepsTheOneActiveCycleIndex() throws Exception {
        schemaMigrator.run(null);
        schemaMigrator.run(null);
        assertThat(count("select count(*) from pg_indexes where indexname = 'uk_match_cycles_one_active'")).isEqualTo(1);
    }

    @Test
    void aMatchThatWasInProgressBeforeCyclesExistedIsAdoptedAsCycleOneWithAllItsData() {
        String id = "legacy-" + UUID.randomUUID().toString().substring(0, 6);
        try {
            Match match = Match.builder().id(id).teamA("India").teamB("Australia").status("UPCOMING").build();
            match.resetToUpcoming(MatchFormat.T20);
            match.setStatus("LIVE");
            match.setCurrentInnings(1);
            matchRepository.save(match);
            inningsRepository.save(Innings.builder().matchId(id).inningsNumber(1).battingTeam("India")
                    .bowlingTeam("Australia").totalRuns(4).legalBalls(1).startedAt(LocalDateTime.now()).build());
            ballRepository.save(legacyBall(id, 1, 1, 4));

            Match adopted = lifecycle.ensureActiveCycle(id, MatchFormat.T20);

            assertThat(adopted.getActiveCycleId()).isNotNull();
            assertThat(adopted.getCycleNumber()).isEqualTo(1L);
            assertThat(matchRepository.findById(id).orElseThrow().getStatus()).isEqualTo("LIVE");
            assertThat(count("select count(*) from balls where match_id = ? and match_cycle_id is null", id)).isZero();
            assertThat(count("select count(*) from innings where match_id = ? and match_cycle_id is null", id)).isZero();
            assertThat(ballRepository.findByMatchCycleIdAndInningsOrderBySeqAsc(adopted.getActiveCycleId(), 1))
                    .extracting(Ball::getCommentary).containsExactly("legacy");
            assertThat(cycleRepository.findByMatchIdAndActiveTrue(id)).isPresent();
        } finally {
            TestData.deleteMatch(jdbc, id);
        }
    }

    @Test
    void endlessInningsDataFromBeforeLifecycleIsArchivedNotDeletedAndAFreshMatchStarts() {
        String id = "legacy-" + UUID.randomUUID().toString().substring(0, 6);
        try {
            matchRepository.save(Match.builder().id(id).teamA("India").teamB("Australia").status("LIVE").build());
            ballRepository.save(legacyBall(id, 1, 17, 1));      // "innings 17": the old endless numbering

            Match fresh = lifecycle.ensureActiveCycle(id, MatchFormat.T20);

            assertThat(fresh.getStatus()).isEqualTo("UPCOMING");
            assertThat(fresh.getFormat()).isEqualTo(MatchFormat.T20);
            List<MatchCycle> cycles = cycleRepository.findByMatchIdOrderByCycleNumberDesc(id, PageRequest.of(0, 5));
            assertThat(cycles).hasSize(2);
            assertThat(cycles.get(0).getActive()).isTrue();
            MatchCycle legacy = cycles.get(1);
            assertThat(legacy.getActive()).isFalse();
            assertThat(legacy.getResult()).contains("Archived");
            assertThat(count("select count(*) from balls where match_id = ? and match_cycle_id = ?", id, legacy.getId()))
                    .as("legacy deliveries are preserved").isEqualTo(1);
        } finally {
            TestData.deleteMatch(jdbc, id);
        }
    }
}