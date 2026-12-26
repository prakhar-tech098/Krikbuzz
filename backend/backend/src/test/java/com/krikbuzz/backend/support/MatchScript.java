package com.krikbuzz.backend.support;

import com.krikbuzz.backend.ball.Ball;
import com.krikbuzz.backend.ball.BallService;
import com.krikbuzz.backend.ball.BallService.NewBall;
import com.krikbuzz.backend.entity.Match;
import com.krikbuzz.backend.match.Innings;
import com.krikbuzz.backend.match.MatchFormat;
import com.krikbuzz.backend.match.MatchLifecycleService;
import com.krikbuzz.backend.repository.MatchRepository;
import com.krikbuzz.backend.simulator.BallGenerator;
import com.krikbuzz.backend.simulator.BallGenerator.InningsState;
import com.krikbuzz.backend.simulator.TeamRosters;
import com.krikbuzz.backend.simulator.TeamRosters.Squad;

import java.util.UUID;

/**
 * Deterministic scripted match: deliveries go through the real BallService (transaction, sequence numbers,
 * lifecycle, events). Batter and bowler names follow the same strike/over rules as the simulator.
 */
public final class MatchScript {

    private final MatchRepository matchRepository;
    private final MatchLifecycleService lifecycle;
    private final BallService ballService;
    private final BallGenerator generator;
    private final TeamRosters rosters;

    private String matchId;
    private MatchFormat format;
    private InningsState state;
    private Squad battingSquad;
    private Squad bowlingSquad;

    public MatchScript(MatchRepository matchRepository, MatchLifecycleService lifecycle, BallService ballService,
                       BallGenerator generator, TeamRosters rosters) {
        this.matchRepository = matchRepository;
        this.lifecycle = lifecycle;
        this.ballService = ballService;
        this.generator = generator;
        this.rosters = rosters;
    }

    public String id() {
        return matchId;
    }

    /** Creates a brand-new match (India vs Australia) with its first match cycle. */
    public String create(MatchFormat format) {
        this.format = format;
        this.matchId = "it-" + UUID.randomUUID().toString().substring(0, 8);
        Match match = Match.builder().id(matchId).teamA("India").teamB("Australia").status("UPCOMING").build();
        match.resetToUpcoming(format);
        matchRepository.save(match);
        lifecycle.ensureActiveCycle(matchId, format);
        return matchId;
    }

    /** Binds this script to an existing match (e.g. after a new cycle was created). */
    public MatchScript attach(String id) {
        this.matchId = id;
        this.format = MatchLifecycleService.formatOf(lifecycle.getMatch(id));
        return this;
    }

    public void start(String tossWinner, String decision) {
        lifecycle.startMatch(matchId, tossWinner, decision);
        beginInnings(1);
    }

    public void nextInnings() {
        lifecycle.startNextInnings(matchId, false);
        beginInnings(lifecycle.getMatch(matchId).getCurrentInnings());
    }

    public void beginInnings(int number) {
        Innings innings = lifecycle.getInnings(matchId, number).orElseThrow();
        state = generator.newInnings(number, innings.getBattingTeam(), innings.getBowlingTeam(), format,
                innings.getTarget());
        battingSquad = rosters.squad(innings.getBattingTeam());
        bowlingSquad = rosters.squad(innings.getBowlingTeam());
    }

    // ---------------------------------------------------------------- deliveries

    private Ball deliver(int runs, int extras, String extraType, boolean wicket, String wicketType,
                         String fielder, boolean legal) {
        int legalBefore = state.legalBalls();
        int over = legalBefore / 6;
        String batsman = battingSquad.players().get(state.striker());
        String bowler = bowlingSquad.bowlers().get(over % bowlingSquad.bowlers().size());
        NewBall delivery = new NewBall(matchId, state.innings(), over, legalBefore % 6 + 1, runs, extras,
                extraType, wicket, wicketType, fielder, batsman, bowler, "scripted", legal);
        Ball saved = ballService.recordBall(delivery);
        generator.apply(state, runs, extras, extraType, wicket, legal);
        return saved;
    }

    public Ball legal(int batRuns) {
        return deliver(batRuns, 0, null, false, null, null, true);
    }

    public Ball wide() {
        return deliver(0, 1, "WIDE", false, null, null, false);
    }

    public Ball noBall(int batRuns) {
        return deliver(batRuns, 1, "NO_BALL", false, null, null, false);
    }

    public Ball bye(int runs) {
        return deliver(0, runs, "BYE", false, null, null, true);
    }

    public Ball wicket(String type, String fielder) {
        return deliver(0, 0, null, true, type, fielder, true);
    }

    public void legalBalls(int count, int batRunsEach) {
        for (int i = 0; i < count; i++) {
            legal(batRunsEach);
        }
    }

    /**
     * Over 1: 4, 1, wide, 6, bowled, bye, dot. Over 2: run out, no-ball + 2.
     * Totals: 16/2 after 1.1 overs (7 legal balls), extras 3.
     */
    public void playScorecardFixture() {
        legal(4);
        legal(1);
        wide();
        legal(6);
        wicket("BOWLED", null);
        bye(1);
        legal(0);
        wicket("RUN_OUT", "T. Hall");
        noBall(2);
    }
}