package com.krikbuzz.backend;

import com.fasterxml.jackson.databind.JsonNode;
import com.krikbuzz.backend.match.MatchFormat;
import com.krikbuzz.backend.support.IntegrationTestBase;
import com.krikbuzz.backend.support.MatchScript;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

class ScorecardIntegrationTest extends IntegrationTestBase {

    private JsonNode named(JsonNode array, String name) {
        for (JsonNode n : array) {
            if (n.get("name").asText().equals(name)) {
                return n;
            }
        }
        throw new AssertionError("No entry named " + name + " in " + array);
    }

    @Test
    void scorecardMatchesHandComputedStatisticsForAScriptedFixture() throws Exception {
        MatchScript m = newScript();
        String id = m.create(MatchFormat.T20);
        m.start("India", "BAT");
        m.playScorecardFixture();

        JsonNode card = get("/api/matches/" + id + "/scorecard", null).body();

        // team: 16/2 after 1.1 overs (7 legal balls; wide and no-ball are not legal), extras 3
        assertThat(card.get("totalRuns").asInt()).isEqualTo(16);
        assertThat(card.get("wickets").asInt()).isEqualTo(2);
        assertThat(card.get("legalBalls").asInt()).isEqualTo(7);
        assertThat(card.get("overs").asText()).isEqualTo("1.1");
        assertThat(card.get("runRate").asDouble()).isCloseTo(13.71, within(0.001));
        assertThat(card.get("extras").asInt()).isEqualTo(3);
        JsonNode extras = card.get("extrasBreakdown");
        assertThat(extras.get("wides").asInt()).isEqualTo(1);
        assertThat(extras.get("noBalls").asInt()).isEqualTo(1);
        assertThat(extras.get("byes").asInt()).isEqualTo(1);
        assertThat(extras.get("legByes").asInt()).isZero();
        assertThat(card.get("battingTeam").asText()).isEqualTo("India");
        assertThat(card.get("inningsComplete").asBoolean()).isFalse();
        assertThat(card.get("innings").asInt()).isEqualTo(1);
        assertThat(card.get("inningsList").size()).isEqualTo(1);

        JsonNode batting = card.get("batting");
        assertThat(batting.size()).isEqualTo(11);

        JsonNode verma = named(batting, "R. Verma");          // 4, 1 and a dot: 5 off 3
        assertThat(verma.get("runs").asInt()).isEqualTo(5);
        assertThat(verma.get("balls").asInt()).isEqualTo(3);
        assertThat(verma.get("fours").asInt()).isEqualTo(1);
        assertThat(verma.get("sixes").asInt()).isZero();
        assertThat(verma.get("strikeRate").asDouble()).isCloseTo(166.67, within(0.001));
        assertThat(verma.get("status").asText()).isEqualTo("BATTING");
        assertThat(verma.get("dismissal").asText()).isEqualTo("not out");

        JsonNode kapoor = named(batting, "S. Kapoor");        // 6 off 2 (the wide is not a ball faced), bowled
        assertThat(kapoor.get("runs").asInt()).isEqualTo(6);
        assertThat(kapoor.get("balls").asInt()).isEqualTo(2);
        assertThat(kapoor.get("sixes").asInt()).isEqualTo(1);
        assertThat(kapoor.get("strikeRate").asDouble()).isCloseTo(300.0, within(0.001));
        assertThat(kapoor.get("isOut").asBoolean()).isTrue();
        assertThat(kapoor.get("dismissal").asText()).isEqualTo("b A. Hughes");

        JsonNode malhotra = named(batting, "V. Malhotra");    // bye faced + run out: 0 off 2, a duck, captain
        assertThat(malhotra.get("runs").asInt()).isZero();
        assertThat(malhotra.get("balls").asInt()).isEqualTo(2);
        assertThat(malhotra.get("dismissal").asText()).isEqualTo("run out (T. Hall)");
        assertThat(malhotra.get("isDuck").asBoolean()).isTrue();
        assertThat(malhotra.get("captain").asBoolean()).isTrue();

        JsonNode nair = named(batting, "A. Nair");            // no-ball bat runs count: 2 off 1, on strike, keeper
        assertThat(nair.get("runs").asInt()).isEqualTo(2);
        assertThat(nair.get("balls").asInt()).isEqualTo(1);
        assertThat(nair.get("onStrike").asBoolean()).isTrue();
        assertThat(nair.get("wicketKeeper").asBoolean()).isTrue();
        assertThat(named(batting, "K. Iyer").get("status").asText()).isEqualTo("YET_TO_BAT");
        assertThat(card.get("striker").asText()).isEqualTo("A. Nair");
        assertThat(card.get("nonStriker").asText()).isEqualTo("R. Verma");

        JsonNode bowling = card.get("bowling");
        assertThat(bowling.size()).isEqualTo(2);
        JsonNode hughes = named(bowling, "A. Hughes");        // bat runs 11 + wide 1; the bye is not charged to him
        assertThat(hughes.get("overs").asText()).isEqualTo("1.0");
        assertThat(hughes.get("runs").asInt()).isEqualTo(12);
        assertThat(hughes.get("wickets").asInt()).isEqualTo(1);
        assertThat(hughes.get("maidens").asInt()).isZero();
        assertThat(hughes.get("economy").asDouble()).isCloseTo(12.0, within(0.001));
        assertThat(hughes.get("wides").asInt()).isEqualTo(1);
        JsonNode cooper = named(bowling, "P. Cooper");        // run out is not his wicket; no-ball costs 3
        assertThat(cooper.get("overs").asText()).isEqualTo("0.1");
        assertThat(cooper.get("runs").asInt()).isEqualTo(3);
        assertThat(cooper.get("wickets").asInt()).isZero();
        assertThat(cooper.get("noBalls").asInt()).isEqualTo(1);
        assertThat(cooper.get("economy").asDouble()).isCloseTo(18.0, within(0.001));

        JsonNode fow = card.get("fallOfWickets");
        assertThat(fow.size()).isEqualTo(2);
        assertThat(fow.get(0).get("wicket").asInt()).isEqualTo(1);
        assertThat(fow.get(0).get("runs").asInt()).isEqualTo(12);
        assertThat(fow.get(0).get("over").asText()).isEqualTo("0.4");
        assertThat(fow.get(0).get("batsman").asText()).isEqualTo("S. Kapoor");
        assertThat(fow.get(1).get("runs").asInt()).isEqualTo(13);
        assertThat(fow.get(1).get("over").asText()).isEqualTo("1.1");
        assertThat(fow.get(1).get("batsman").asText()).isEqualTo("V. Malhotra");

        // the scoreboard endpoint agrees with the scorecard
        JsonNode board = get("/api/matches/" + id + "/scoreboard", null).body();
        assertThat(board.get("runs").asInt()).isEqualTo(16);
        assertThat(board.get("overs").asText()).isEqualTo("1.1");
    }

    @Test
    void aMaidenIgnoresByesButNotWides() throws Exception {
        MatchScript m = newScript();
        String id = m.create(MatchFormat.T20);
        m.start("India", "BAT");

        m.legalBalls(5, 0);
        m.bye(1);                       // over 1: six legal balls, nothing charged to the bowler -> maiden
        m.legalBalls(3, 0);
        m.wide();                       // over 2: the wide costs a run -> not a maiden
        m.legalBalls(3, 0);

        JsonNode bowling = get("/api/matches/" + id + "/scorecard", null).body().get("bowling");
        JsonNode first = named(bowling, "A. Hughes");
        assertThat(first.get("maidens").asInt()).isEqualTo(1);
        assertThat(first.get("runs").asInt()).isZero();
        assertThat(first.get("overs").asText()).isEqualTo("1.0");
        JsonNode second = named(bowling, "P. Cooper");
        assertThat(second.get("maidens").asInt()).isZero();
        assertThat(second.get("runs").asInt()).isEqualTo(1);
        assertThat(second.get("overs").asText()).isEqualTo("1.0");
    }

    @Test
    void inningsTransitionsKeepSeparateScorecardsAndOnlyExistingInnings() throws Exception {
        MatchScript m = newScript();
        String id = m.create(MatchFormat.T20);
        m.start("India", "BAT");
        m.legalBalls(120, 1);                                  // 120/0 in 20.0 overs
        m.nextInnings();
        m.legalBalls(6, 4);                                    // Australia 24/0 after one over

        JsonNode latest = get("/api/matches/" + id + "/scorecard", null).body();
        assertThat(latest.get("innings").asInt()).isEqualTo(2);
        assertThat(latest.get("battingTeam").asText()).isEqualTo("Australia");
        assertThat(latest.get("target").asInt()).isEqualTo(121);
        assertThat(latest.get("totalRuns").asInt()).isEqualTo(24);
        assertThat(latest.get("inningsList").size()).isEqualTo(2);

        JsonNode first = get("/api/matches/" + id + "/scorecard?innings=1", null).body();
        assertThat(first.get("battingTeam").asText()).isEqualTo("India");
        assertThat(first.get("totalRuns").asInt()).isEqualTo(120);
        assertThat(first.get("overs").asText()).isEqualTo("20.0");
        assertThat(first.get("inningsComplete").asBoolean()).isTrue();
        assertThat(first.get("endReason").asText()).isEqualTo("OVERS_COMPLETE");

        assertThat(get("/api/matches/" + id + "/scorecard?innings=3", null).status()).isEqualTo(404);
    }
}