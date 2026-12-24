package com.krikbuzz.backend.match;

import com.krikbuzz.backend.ball.Ball;
import com.krikbuzz.backend.ball.BallRepository;
import com.krikbuzz.backend.entity.Match;
import com.krikbuzz.backend.exception.ApiException;
import com.krikbuzz.backend.exception.ResourceNotFoundException;
import com.krikbuzz.backend.match.MatchRules.EndReason;
import com.krikbuzz.backend.match.MatchRules.Outcome;
import com.krikbuzz.backend.match.MatchRules.Score;
import com.krikbuzz.backend.repository.MatchRepository;
import jakarta.persistence.EntityManager;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

@Service
public class MatchLifecycleService {

    private static final Logger log = LoggerFactory.getLogger(MatchLifecycleService.class);

    private final MatchRepository matchRepository;
    private final InningsRepository inningsRepository;
    private final BallRepository ballRepository;
    private final ApplicationEventPublisher publisher;
    private final EntityManager entityManager;

    public MatchLifecycleService(MatchRepository matchRepository,
                                 InningsRepository inningsRepository,
                                 BallRepository ballRepository,
                                 ApplicationEventPublisher publisher,
                                 EntityManager entityManager) {
        this.matchRepository = matchRepository;
        this.inningsRepository = inningsRepository;
        this.ballRepository = ballRepository;
        this.publisher = publisher;
        this.entityManager = entityManager;
    }

    public static MatchFormat formatOf(Match match) {
        return match.getFormat() == null ? MatchFormat.T20 : match.getFormat();
    }

    // ---------------------------------------------------------------- reads

    @Transactional(readOnly = true)
    public Match getMatch(String matchId) {
        return matchRepository.findById(matchId)
                .orElseThrow(() -> new ResourceNotFoundException("Match not found: " + matchId));
    }

    @Transactional(readOnly = true)
    public Optional<Innings> getInnings(String matchId, int inningsNumber) {
        return inningsRepository.findByMatchIdAndInningsNumber(matchId, inningsNumber);
    }

    @Transactional(readOnly = true)
    public List<Score> scores(String matchId) {
        return inningsRepository.findByMatchIdOrderByInningsNumberAsc(matchId).stream()
                .map(MatchLifecycleService::toScore).toList();
    }

    @Transactional(readOnly = true)
    public boolean isFollowOnAvailable(String matchId) {
        Match match = getMatch(matchId);
        List<Score> done = scores(matchId).stream().filter(Score::completed).toList();
        return MatchRules.followOnAvailable(formatOf(match), done);
    }

    /** True for data written before the lifecycle existed (endless innings numbering, no innings rows). */
    @Transactional(readOnly = true)
    public boolean isLegacy(String matchId) {
        Match match = getMatch(matchId);
        boolean ballsWithoutInnings = ballRepository.findMaxSeq(matchId) > 0
                && inningsRepository.countByMatchId(matchId) == 0;
        boolean preLifecycleRow = match.getFormat() == null
                && !MatchStatus.UPCOMING.name().equals(match.getStatus());
        return ballsWithoutInnings || preLifecycleRow;
    }

    // ---------------------------------------------------------------- guard + per-ball update

    /** Called by BallService inside its transaction: no delivery may be recorded outside a live innings. */
    public void assertAcceptingDeliveries(Match match, int innings) {
        if (!MatchStatus.LIVE.name().equals(match.getStatus())) {
            throw new ApiException(HttpStatus.CONFLICT,
                    "Match " + match.getId() + " is not live (" + match.getStatus() + ")");
        }
        if (match.getCurrentInnings() == null || match.getCurrentInnings() != innings) {
            throw new ApiException(HttpStatus.CONFLICT, "Innings " + innings + " is not the current innings");
        }
    }

    /** Called by BallService inside the ball's transaction, after the ball is saved. */
    public void afterDelivery(Match match, Ball ball) {
        Innings innings = inningsRepository.findByMatchIdAndInningsNumber(match.getId(), ball.getInnings())
                .orElseThrow(() -> new ResourceNotFoundException("Innings " + ball.getInnings() + " not found"));

        innings.setTotalRuns(innings.getTotalRuns() + ball.getRuns() + ball.getExtras());
        innings.setExtras(innings.getExtras() + ball.getExtras());
        if (Boolean.TRUE.equals(ball.getWicket())) {
            innings.setWickets(innings.getWickets() + 1);
        }
        if (Boolean.TRUE.equals(ball.getLegalDelivery())) {
            innings.setLegalBalls(innings.getLegalBalls() + 1);
        }
        evaluateInnings(match, innings);
    }

    // ---------------------------------------------------------------- transitions

    /** UPCOMING -> LIVE: records the toss and starts innings 1. */
    @Transactional
    public Match startMatch(String matchId, String tossWinner, String tossDecision) {
        Match match = lock(matchId);
        requireStatus(match, MatchStatus.UPCOMING, "start");
        if (!tossWinner.equals(match.getTeamA()) && !tossWinner.equals(match.getTeamB())) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "Toss winner must be one of the two teams");
        }
        if (!"BAT".equals(tossDecision) && !"BOWL".equals(tossDecision)) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "Toss decision must be BAT or BOWL");
        }

        MatchFormat format = formatOf(match);
        match.setFormat(format);
        match.setOversPerInnings(format.oversPerInnings());
        match.setInningsLimit(format.maxInnings());

        String battingFirst = "BAT".equals(tossDecision)
                ? tossWinner : MatchRules.opponent(match.getTeamA(), match.getTeamB(), tossWinner);
        String bowlingFirst = MatchRules.opponent(match.getTeamA(), match.getTeamB(), battingFirst);

        match.setTossWinner(tossWinner);
        match.setTossDecision(tossDecision);
        transition(match, MatchStatus.LIVE);
        match.setCurrentInnings(1);
        match.setTarget(null);
        match.setStartedAt(LocalDateTime.now());
        inningsRepository.save(newInnings(match, 1, battingFirst, bowlingFirst, null));

        log.info("Match {} started: {} won the toss and chose to {}", matchId, tossWinner, tossDecision);
        publish(match, "MATCH_STARTED");
        return match;
    }

    /** INNINGS_BREAK -> LIVE: starts the next innings (with a target when it is the chase). */
    @Transactional
    public Match startNextInnings(String matchId, boolean followOn) {
        Match match = lock(matchId);
        requireStatus(match, MatchStatus.INNINGS_BREAK, "start the next innings");

        MatchFormat format = formatOf(match);
        List<Score> done = scores(matchId).stream().filter(Score::completed).toList();
        int next = done.size() + 1;
        if (next > format.maxInnings()) {
            throw new ApiException(HttpStatus.CONFLICT, format + " allows at most " + format.maxInnings() + " innings");
        }
        if (followOn && !MatchRules.followOnAvailable(format, done)) {
            throw new ApiException(HttpStatus.CONFLICT, "The follow-on is not available");
        }

        String batting = MatchRules.nextBattingTeam(format, match.getTeamA(), match.getTeamB(), done, followOn);
        String bowling = MatchRules.opponent(match.getTeamA(), match.getTeamB(), batting);
        Integer target = MatchRules.chaseTarget(format, done, batting, next);

        transition(match, MatchStatus.LIVE);
        match.setCurrentInnings(next);
        match.setTarget(target);
        inningsRepository.save(newInnings(match, next, batting, bowling, target));

        log.info("Match {} innings {} started: {} batting{}", matchId, next, batting,
                target == null ? "" : ", target " + target);
        publish(match, "INNINGS_STARTED");
        return match;
    }

    /** Test cricket: the batting captain declares. Not allowed in the final innings. */
    @Transactional
    public void declareInnings(String matchId) {
        Match match = lock(matchId);
        requireStatus(match, MatchStatus.LIVE, "declare");
        MatchFormat format = formatOf(match);
        if (format != MatchFormat.TEST || match.getCurrentInnings() >= format.maxInnings()) {
            throw new ApiException(HttpStatus.CONFLICT, "A declaration is not possible now");
        }
        Innings innings = inningsRepository.findByMatchIdAndInningsNumber(matchId, match.getCurrentInnings())
                .orElseThrow(() -> new ResourceNotFoundException("Current innings not found"));
        innings.setDeclared(true);
        evaluateInnings(match, innings);
    }

    /** Any unfinished state -> ABANDONED or NO_RESULT. */
    @Transactional
    public void abandonMatch(String matchId, boolean noResult) {
        Match match = lock(matchId);
        MatchStatus target = noResult ? MatchStatus.NO_RESULT : MatchStatus.ABANDONED;
        transition(match, target);
        match.setWinner(null);
        match.setResult(noResult ? "No result" : "Match abandoned");
        match.setCompletedAt(LocalDateTime.now());
        publish(match, target.name());
    }

    /** Wipes a match's simulated data and returns it to UPCOMING (used for legacy data and admin resets). */
    @Transactional
    public void resetMatchData(String matchId, MatchFormat format) {
        Match match = lock(matchId);
        entityManager.createQuery("delete from Ball b where b.matchId = :id").setParameter("id", matchId).executeUpdate();
        entityManager.createQuery("delete from Innings i where i.matchId = :id").setParameter("id", matchId).executeUpdate();
        entityManager.createQuery("delete from Prediction p where p.matchId = :id").setParameter("id", matchId).executeUpdate();
        match.resetToUpcoming(format);
        log.warn("Match {} reset to UPCOMING ({})", matchId, format);
        publish(match, "MATCH_RESET");
    }

    // ---------------------------------------------------------------- internals

    private void evaluateInnings(Match match, Innings innings) {
        MatchFormat format = formatOf(match);
        List<Score> scores = scores(match.getId());
        Score current = scores.stream()
                .filter(s -> s.innings() == innings.getInningsNumber())
                .findFirst().orElseThrow();
        MatchRules.inningsEnd(format, scores, current)
                .ifPresent(reason -> closeInnings(match, innings, format, reason));
    }

    private void closeInnings(Match match, Innings innings, MatchFormat format, EndReason reason) {
        innings.setCompleted(true);
        innings.setEndReason(reason.name());
        innings.setCompletedAt(LocalDateTime.now());

        List<Score> done = scores(match.getId()).stream().filter(Score::completed).toList();
        Optional<Outcome> outcome = MatchRules.outcome(format, done, reason);

        if (outcome.isPresent()) {
            transition(match, MatchStatus.COMPLETED);
            match.setWinner(outcome.get().winner());
            match.setResult(outcome.get().text());
            match.setCompletedAt(LocalDateTime.now());
            match.setPlayerOfTheMatch(playerOfTheMatch(match.getId(), done, outcome.get().winner()));
            log.info("Match {} completed: {}", match.getId(), outcome.get().text());
            publish(match, "MATCH_COMPLETED");
            return;
        }

        transition(match, MatchStatus.INNINGS_BREAK);
        String next = MatchRules.nextBattingTeam(format, match.getTeamA(), match.getTeamB(), done, false);
        match.setTarget(MatchRules.chaseTarget(format, done, next, done.size() + 1));
        log.info("Match {} innings {} ended ({}): innings break", match.getId(), innings.getInningsNumber(), reason);
        publish(match, "INNINGS_BREAK");
    }

    /** Best performer by a simple impact score, from the stored deliveries (winning side if there is one). */
    private String playerOfTheMatch(String matchId, List<Score> done, String winner) {
        Map<String, Integer> points = new HashMap<>();
        Map<String, String> teamOf = new HashMap<>();

        for (Score s : done) {
            String bowlingTeam = done.stream().map(Score::team).filter(t -> !t.equals(s.team())).findFirst().orElse("");
            for (Ball b : ballRepository.findByMatchIdAndInningsOrderBySeqAsc(matchId, s.innings())) {
                credit(points, teamOf, s.team(), b.getBatsman(), b.getRuns());
                if (Boolean.TRUE.equals(b.getWicket())) {
                    if (!"RUN_OUT".equals(b.getWicketType())) {
                        credit(points, teamOf, bowlingTeam, b.getBowler(), 20);
                    }
                    if (b.getFielder() != null && !b.getFielder().equals(b.getBowler())) {
                        credit(points, teamOf, bowlingTeam, b.getFielder(), 8);
                    }
                }
            }
        }

        return points.entrySet().stream()
                .filter(e -> winner == null || winner.equals(teamOf.get(e.getKey())))
                .max(Map.Entry.<String, Integer>comparingByValue().thenComparing(Map.Entry.comparingByKey(Comparator.reverseOrder())))
                .map(Map.Entry::getKey)
                .orElse(null);
    }

    private void credit(Map<String, Integer> points, Map<String, String> teamOf, String team, String player, int value) {
        points.merge(player, value, Integer::sum);
        teamOf.putIfAbsent(player, team);
    }

    private Match lock(String matchId) {
        return matchRepository.findByIdForUpdate(matchId)
                .orElseThrow(() -> new ResourceNotFoundException("Match not found: " + matchId));
    }

    private void requireStatus(Match match, MatchStatus expected, String action) {
        if (!expected.name().equals(match.getStatus())) {
            throw new ApiException(HttpStatus.CONFLICT,
                    "Cannot " + action + ": match is " + match.getStatus() + ", expected " + expected);
        }
    }

    private void transition(Match match, MatchStatus to) {
        MatchStatus from = MatchStatus.valueOf(match.getStatus());
        if (!from.canTransitionTo(to)) {
            throw new ApiException(HttpStatus.CONFLICT, "Illegal match transition " + from + " -> " + to);
        }
        match.setStatus(to.name());
    }

    private Innings newInnings(Match match, int number, String batting, String bowling, Integer target) {
        return Innings.builder()
                .matchId(match.getId())
                .inningsNumber(number)
                .battingTeam(batting)
                .bowlingTeam(bowling)
                .target(target)
                .startedAt(LocalDateTime.now())
                .build();
    }

    private void publish(Match match, String event) {
        publisher.publishEvent(new MatchStateChangedEvent(match.getId(), event, MatchStateChangedEvent.Snapshot.from(match)));
    }

    private static Score toScore(Innings i) {
        return new Score(i.getInningsNumber(), i.getBattingTeam(), i.getTotalRuns(), i.getWickets(),
                i.getLegalBalls(), Boolean.TRUE.equals(i.getCompleted()), Boolean.TRUE.equals(i.getDeclared()),
                i.getTarget());
    }
}