package com.krikbuzz.backend.scorecard;

import com.krikbuzz.backend.ball.Ball;
import com.krikbuzz.backend.ball.BallRepository;
import com.krikbuzz.backend.entity.Match;
import com.krikbuzz.backend.exception.ResourceNotFoundException;
import com.krikbuzz.backend.scorecard.ScorecardResponse.BatterLine;
import com.krikbuzz.backend.scorecard.ScorecardResponse.BowlerLine;
import com.krikbuzz.backend.scorecard.ScorecardResponse.ExtrasBreakdown;
import com.krikbuzz.backend.scorecard.ScorecardResponse.FallOfWicket;
import com.krikbuzz.backend.scorecard.ScorecardResponse.InningsSummary;
import com.krikbuzz.backend.service.MatchService;
import com.krikbuzz.backend.simulator.BallGenerator;
import com.krikbuzz.backend.simulator.BallGenerator.InningsState;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Builds a full scorecard purely from the stored deliveries of one innings, inside a single
 * repeatable-read snapshot so every number is consistent.
 *
 * Rules: wides are not balls faced; no-balls and wides are not legal deliveries; byes and leg-byes are
 * legal, count to the team total but not against the bowler; run outs are not credited to the bowler;
 * a maiden is a complete over of 6 legal balls by one bowler with no bat runs, wides or no-balls.
 */
@Service
public class ScorecardService {

    private static final int MAX_INNINGS_TABS = 8;

    private static final class BatterAgg {
        int runs;
        int balls;
        int fours;
        int sixes;
        boolean out;
        String wicketType;
        String bowler;
        String fielder;
    }

    private static final class BowlerAgg {
        int legalBalls;
        int runs;
        int wickets;
        int maidens;
        int wides;
        int noBalls;
    }

    private static final class OverAgg {
        final String bowler;
        int legal;
        int conceded;

        OverAgg(String bowler) {
            this.bowler = bowler;
        }
    }

    private final MatchService matchService;
    private final BallRepository ballRepository;
    private final InningsSummaryRepository summaryRepository;
    private final BallGenerator generator;
    private final TransactionTemplate snapshotTx;

    public ScorecardService(MatchService matchService,
                            BallRepository ballRepository,
                            InningsSummaryRepository summaryRepository,
                            BallGenerator generator,
                            PlatformTransactionManager transactionManager) {
        this.matchService = matchService;
        this.ballRepository = ballRepository;
        this.summaryRepository = summaryRepository;
        this.generator = generator;
        this.snapshotTx = new TransactionTemplate(transactionManager);
        this.snapshotTx.setReadOnly(true);
        this.snapshotTx.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ);
    }

    /** @param inningsParam innings to show, or null for the latest */
    public ScorecardResponse getScorecard(String matchId, Integer inningsParam) {
        Match match = matchService.getMatchById(matchId);
        return snapshotTx.execute(status -> build(match, matchId, inningsParam));
    }

    private ScorecardResponse build(Match match, String matchId, Integer inningsParam) {
        Integer latest = ballRepository.findMaxInnings(matchId);
        int latestInnings = latest == null ? 1 : latest;
        int innings = inningsParam == null ? latestInnings : inningsParam;
        if (innings < 1 || innings > latestInnings) {
            throw new ResourceNotFoundException("Innings not found: " + innings);
        }

        List<Ball> balls = ballRepository.findByMatchIdAndInningsOrderBySeqAsc(matchId, innings);
        long lastSeq = ballRepository.findMaxSeq(matchId);

        // ----- aggregate every delivery once -----
        Map<String, BatterAgg> batters = new HashMap<>();
        Map<String, BowlerAgg> bowlers = new LinkedHashMap<>();
        Map<String, OverAgg> overs = new HashMap<>();
        List<FallOfWicket> fallOfWickets = new ArrayList<>();

        int totalRuns = 0;
        int extrasTotal = 0;
        int wides = 0;
        int noBalls = 0;
        int byes = 0;
        int legByes = 0;
        int wickets = 0;
        int legalBalls = 0;

        for (Ball b : balls) {
            boolean legal = Boolean.TRUE.equals(b.getLegalDelivery());
            boolean wicket = Boolean.TRUE.equals(b.getWicket());
            String type = b.getExtraType();
            int bat = b.getRuns();
            int ex = b.getExtras();

            totalRuns += bat + ex;
            extrasTotal += ex;
            if ("WIDE".equals(type)) wides += ex;
            else if ("NO_BALL".equals(type)) noBalls += ex;
            else if ("BYE".equals(type)) byes += ex;
            else if ("LEG_BYE".equals(type)) legByes += ex;
            if (legal) legalBalls++;

            BatterAgg batter = batters.computeIfAbsent(b.getBatsman(), k -> new BatterAgg());
            if (!"WIDE".equals(type)) batter.balls++;
            batter.runs += bat;
            if (bat == 4) batter.fours++;
            if (bat == 6) batter.sixes++;

            int conceded = bat + (("WIDE".equals(type) || "NO_BALL".equals(type)) ? ex : 0);
            BowlerAgg bowler = bowlers.computeIfAbsent(b.getBowler(), k -> new BowlerAgg());
            bowler.runs += conceded;
            if (legal) bowler.legalBalls++;
            if ("WIDE".equals(type)) bowler.wides += ex;
            if ("NO_BALL".equals(type)) bowler.noBalls += ex;

            OverAgg over = overs.computeIfAbsent(b.getOverNumber() + "|" + b.getBowler(),
                    k -> new OverAgg(b.getBowler()));
            over.conceded += conceded;
            if (legal) over.legal++;

            if (wicket) {
                wickets++;
                batter.out = true;
                batter.wicketType = b.getWicketType();
                batter.bowler = b.getBowler();
                batter.fielder = b.getFielder();
                if (!"RUN_OUT".equals(b.getWicketType())) {
                    bowler.wickets++;
                }
                fallOfWickets.add(new FallOfWicket(wickets, totalRuns, oversText(legalBalls), b.getBatsman()));
            }
        }

        for (OverAgg over : overs.values()) {
            if (over.legal == 6 && over.conceded == 0) {
                bowlers.get(over.bowler).maidens++;
            }
        }

        // ----- who is at the crease (same state machine the simulator uses) -----
        List<String> battingOrder = generator.battingOrder(innings);
        InningsState state = generator.restore(innings, balls);
        boolean complete = generator.isComplete(state);
        String strikerName = battingOrder.get(state.striker());
        String nonStrikerName = battingOrder.get(state.nonStriker());
        String captain = generator.captain(innings);
        String keeper = generator.wicketKeeper(innings);

        List<BatterLine> batting = new ArrayList<>();
        for (String name : battingOrder) {
            BatterAgg a = batters.get(name);
            boolean isOut = a != null && a.out;
            boolean active = !isOut && (name.equals(strikerName) || name.equals(nonStrikerName));

            String status;
            if (isOut) status = "OUT";
            else if (active) status = complete ? "NOT_OUT" : "BATTING";
            else status = a != null ? "NOT_OUT" : "YET_TO_BAT";

            int runs = a == null ? 0 : a.runs;
            int faced = a == null ? 0 : a.balls;
            String dismissal = isOut ? dismissalText(a.wicketType, a.bowler, a.fielder)
                    : "YET_TO_BAT".equals(status) ? "yet to bat" : "not out";

            batting.add(new BatterLine(
                    name,
                    name.equals(captain),
                    name.equals(keeper),
                    status,
                    runs,
                    faced,
                    a == null ? 0 : a.fours,
                    a == null ? 0 : a.sixes,
                    rate(runs, faced, 100),
                    dismissal,
                    isOut ? a.wicketType : null,
                    isOut ? a.bowler : null,
                    isOut ? a.fielder : null,
                    isOut,
                    isOut && runs == 0,
                    !complete && !isOut && name.equals(strikerName)));
        }

        List<BowlerLine> bowling = new ArrayList<>();
        bowlers.forEach((name, a) -> bowling.add(new BowlerLine(
                name, oversText(a.legalBalls), a.legalBalls, a.maidens, a.runs, a.wickets,
                rate(a.runs, a.legalBalls, 6), a.wides, a.noBalls)));

        // ----- innings tabs -----
        List<InningsSummary> inningsList = new ArrayList<>();
        for (InningsSummaryRepository.Row row : summaryRepository.summaries(matchId,
                Math.max(0, latestInnings - MAX_INNINGS_TABS))) {
            int rowInnings = row.getInnings();
            int rowWickets = row.getWickets().intValue();
            int rowLegal = row.getLegalBalls().intValue();
            boolean rowComplete = rowInnings < latestInnings
                    || rowWickets >= BallGenerator.MAX_WICKETS || rowLegal >= BallGenerator.MAX_LEGAL_BALLS;
            inningsList.add(new InningsSummary(rowInnings, teamOf(match, rowInnings),
                    row.getRuns().intValue(), rowWickets, oversText(rowLegal), rowComplete));
        }
        if (inningsList.stream().noneMatch(i -> i.innings() == latestInnings)) {
            inningsList.add(new InningsSummary(latestInnings, teamOf(match, latestInnings), 0, 0, "0.0", false));
        }

        return new ScorecardResponse(
                matchId,
                match.getStatus(),
                innings,
                latestInnings,
                teamOf(match, innings),
                teamOf(match, innings + 1),
                totalRuns,
                wickets,
                oversText(legalBalls),
                rate(totalRuns, legalBalls, 6),
                extrasTotal,
                legalBalls,
                complete,
                lastSeq,
                complete ? null : strikerName,
                complete ? null : nonStrikerName,
                new ExtrasBreakdown(wides, noBalls, byes, legByes, extrasTotal),
                batting,
                bowling,
                fallOfWickets,
                inningsList);
    }

    /** Mirrors the simulator: odd innings are batted by team A, even innings by team B. */
    private String teamOf(Match match, int innings) {
        return innings % 2 == 1 ? match.getTeamA() : match.getTeamB();
    }

    private static String oversText(int legalBalls) {
        return (legalBalls / 6) + "." + (legalBalls % 6);
    }

    private static BigDecimal rate(long numerator, long denominator, int multiplier) {
        if (denominator == 0) {
            return BigDecimal.ZERO.setScale(2);
        }
        return BigDecimal.valueOf(numerator * multiplier)
                .divide(BigDecimal.valueOf(denominator), 2, RoundingMode.HALF_UP);
    }

    private static String dismissalText(String type, String bowler, String fielder) {
        if (type == null) {
            return "out";
        }
        return switch (type) {
            case "BOWLED" -> "b " + bowler;
            case "CAUGHT" -> fielder == null ? "caught b " + bowler
                    : fielder.equals(bowler) ? "c & b " + bowler : "c " + fielder + " b " + bowler;
            case "LBW" -> "lbw b " + bowler;
            case "STUMPED" -> fielder == null ? "stumped b " + bowler : "st " + fielder + " b " + bowler;
            case "RUN_OUT" -> fielder == null ? "run out" : "run out (" + fielder + ")";
            default -> "out";
        };
    }
}