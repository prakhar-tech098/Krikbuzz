package com.krikbuzz.backend.scorecard;

import com.krikbuzz.backend.ball.Ball;
import com.krikbuzz.backend.ball.BallRepository;
import com.krikbuzz.backend.entity.Match;
import com.krikbuzz.backend.exception.ResourceNotFoundException;
import com.krikbuzz.backend.match.Innings;
import com.krikbuzz.backend.match.InningsRepository;
import com.krikbuzz.backend.match.MatchFormat;
import com.krikbuzz.backend.match.MatchLifecycleService;
import com.krikbuzz.backend.repository.MatchRepository;
import com.krikbuzz.backend.scorecard.ScorecardResponse.BatterLine;
import com.krikbuzz.backend.scorecard.ScorecardResponse.BowlerLine;
import com.krikbuzz.backend.scorecard.ScorecardResponse.ExtrasBreakdown;
import com.krikbuzz.backend.scorecard.ScorecardResponse.FallOfWicket;
import com.krikbuzz.backend.scorecard.ScorecardResponse.InningsSummary;
import com.krikbuzz.backend.simulator.BallGenerator;
import com.krikbuzz.backend.simulator.BallGenerator.InningsState;
import com.krikbuzz.backend.simulator.TeamRosters;
import com.krikbuzz.backend.simulator.TeamRosters.Squad;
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
 * Builds a full scorecard purely from the stored deliveries of one innings of one match cycle, inside a single
 * repeatable-read snapshot.
 *
 * Rules: wides are not balls faced; wides and no-balls are not legal deliveries; byes and leg-byes are
 * legal, count to the team total but not against the bowler; run outs are not credited to the bowler;
 * a maiden is a complete over of 6 legal balls by one bowler with no bat runs, wides or no-balls.
 */
@Service
public class ScorecardService {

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

    private final MatchRepository matchRepository;
    private final BallRepository ballRepository;
    private final InningsRepository inningsRepository;
    private final BallGenerator generator;
    private final TeamRosters rosters;
    private final TransactionTemplate snapshotTx;

    public ScorecardService(MatchRepository matchRepository,
                            BallRepository ballRepository,
                            InningsRepository inningsRepository,
                            BallGenerator generator,
                            TeamRosters rosters,
                            PlatformTransactionManager transactionManager) {
        this.matchRepository = matchRepository;
        this.ballRepository = ballRepository;
        this.inningsRepository = inningsRepository;
        this.generator = generator;
        this.rosters = rosters;
        this.snapshotTx = new TransactionTemplate(transactionManager);
        this.snapshotTx.setReadOnly(true);
        this.snapshotTx.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ);
    }

    /** Scorecard of the ACTIVE match cycle. @param inningsParam innings number, or null for the latest. */
    public ScorecardResponse getScorecard(String matchId, Integer inningsParam) {
        return snapshotTx.execute(status -> {
            Match match = matchRepository.findById(matchId)
                    .orElseThrow(() -> new ResourceNotFoundException("Match not found: " + matchId));
            return build(match, match.getActiveCycleId(), inningsParam);
        });
    }

    /** Every innings scorecard of one cycle (stored as the cycle's final scorecard). */
    public List<ScorecardResponse> getCycleScorecards(Match match, String cycleId) {
        return snapshotTx.execute(status -> {
            List<ScorecardResponse> out = new ArrayList<>();
            for (Innings innings : inningsRepository.findByMatchCycleIdOrderByInningsNumberAsc(cycleId)) {
                out.add(build(match, cycleId, innings.getInningsNumber()));
            }
            return out;
        });
    }

    private ScorecardResponse build(Match match, String cycleId, Integer inningsParam) {
        String matchId = match.getId();
        MatchFormat format = MatchLifecycleService.formatOf(match);
        List<Innings> allInnings = inningsRepository.findByMatchCycleIdOrderByInningsNumberAsc(cycleId);
        long lastSeq = ballRepository.findMaxSeq(matchId);
        List<InningsSummary> inningsList = allInnings.stream().map(ScorecardService::summary).toList();

        if (allInnings.isEmpty()) {
            if (inningsParam != null) {
                throw new ResourceNotFoundException("Innings not found: " + inningsParam);
            }
            return new ScorecardResponse(matchId, cycleId, match.getStatus(), 0, 0, null, null, 0, 0, "0.0",
                    rate(0, 0, 6), 0, 0, false, false, null, null, format.oversPerInnings(), lastSeq,
                    null, null, new ExtrasBreakdown(0, 0, 0, 0, 0), List.of(), List.of(), List.of(), inningsList);
        }

        int latestInnings = allInnings.get(allInnings.size() - 1).getInningsNumber();
        int number = inningsParam == null ? latestInnings : inningsParam;
        Innings inn = allInnings.stream()
                .filter(i -> i.getInningsNumber() == number)
                .findFirst()
                .orElseThrow(() -> new ResourceNotFoundException("Innings not found: " + number));

        List<Ball> balls = ballRepository.findByMatchCycleIdAndInningsOrderBySeqAsc(cycleId, number);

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
        Squad squad = rosters.squad(inn.getBattingTeam());
        List<String> battingOrder = squad.players();
        InningsState state = generator.restore(number, inn.getBattingTeam(), inn.getBowlingTeam(), format,
                inn.getTarget(), balls);
        boolean complete = Boolean.TRUE.equals(inn.getCompleted());
        String strikerName = battingOrder.get(state.striker());
        String nonStrikerName = battingOrder.get(state.nonStriker());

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
                    name.equals(squad.captain()),
                    name.equals(squad.keeper()),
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

        return new ScorecardResponse(
                matchId,
                cycleId,
                match.getStatus(),
                number,
                latestInnings,
                inn.getBattingTeam(),
                inn.getBowlingTeam(),
                totalRuns,
                wickets,
                oversText(legalBalls),
                rate(totalRuns, legalBalls, 6),
                extrasTotal,
                legalBalls,
                complete,
                Boolean.TRUE.equals(inn.getDeclared()),
                inn.getEndReason(),
                inn.getTarget(),
                format.oversPerInnings(),
                lastSeq,
                complete ? null : strikerName,
                complete ? null : nonStrikerName,
                new ExtrasBreakdown(wides, noBalls, byes, legByes, extrasTotal),
                batting,
                bowling,
                fallOfWickets,
                inningsList);
    }

    private static InningsSummary summary(Innings i) {
        return new InningsSummary(i.getInningsNumber(), i.getBattingTeam(), i.getBowlingTeam(), i.getTotalRuns(),
                i.getWickets(), oversText(i.getLegalBalls()), i.getLegalBalls(),
                Boolean.TRUE.equals(i.getCompleted()), Boolean.TRUE.equals(i.getDeclared()),
                i.getEndReason(), i.getTarget());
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