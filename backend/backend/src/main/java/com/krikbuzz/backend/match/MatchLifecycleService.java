package com.krikbuzz.backend.match;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.krikbuzz.backend.ball.Ball;
import com.krikbuzz.backend.ball.BallRepository;
import com.krikbuzz.backend.entity.Match;
import com.krikbuzz.backend.exception.ApiException;
import com.krikbuzz.backend.exception.ResourceNotFoundException;
import com.krikbuzz.backend.match.MatchRules.EndReason;
import com.krikbuzz.backend.match.MatchRules.Outcome;
import com.krikbuzz.backend.match.MatchRules.Score;
import com.krikbuzz.backend.repository.MatchRepository;
import com.krikbuzz.backend.scorecard.ScorecardService;
import jakarta.persistence.EntityManager;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * The single owner of match, innings and match-cycle state. Every transition runs in the transaction that
 * holds the match row lock. The public match id stays "demo"; every match played under it is a cycle.
 */
@Service
public class MatchLifecycleService {

    private static final Logger log = LoggerFactory.getLogger(MatchLifecycleService.class);

    private final MatchRepository matchRepository;
    private final MatchCycleRepository cycleRepository;
    private final InningsRepository inningsRepository;
    private final BallRepository ballRepository;
    private final ApplicationEventPublisher publisher;
    private final EntityManager entityManager;
    private final ScorecardService scorecardService;
    private final ObjectMapper objectMapper;

    public MatchLifecycleService(MatchRepository matchRepository,
                                 MatchCycleRepository cycleRepository,
                                 InningsRepository inningsRepository,
                                 BallRepository ballRepository,
                                 ApplicationEventPublisher publisher,
                                 EntityManager entityManager,
                                 ScorecardService scorecardService,
                                 ObjectMapper objectMapper) {
        this.matchRepository = matchRepository;
        this.cycleRepository = cycleRepository;
        this.inningsRepository = inningsRepository;
        this.ballRepository = ballRepository;
        this.publisher = publisher;
        this.entityManager = entityManager;
        this.scorecardService = scorecardService;
        this.objectMapper = objectMapper;
    }

    public static MatchFormat formatOf(Match match) {
        return match.getFormat() == null ? MatchFormat.T20 : match.getFormat();
    }

    // ---------------------------------------------------------------- reads (active cycle)

    @Transactional(readOnly = true)
    public Match getMatch(String matchId) {
        return matchRepository.findById(matchId)
                .orElseThrow(() -> new ResourceNotFoundException("Match not found: " + matchId));
    }

    @Transactional(readOnly = true)
    public Optional<Innings> getInnings(String matchId, int inningsNumber) {
        Match match = getMatch(matchId);
        return inningsRepository.findByMatchCycleIdAndInningsNumber(match.getActiveCycleId(), inningsNumber);
    }

    @Transactional(readOnly = true)
    public List<Score> scores(String matchId) {
        return scoresOf(getMatch(matchId).getActiveCycleId());
    }

    @Transactional(readOnly = true)
    public boolean isFollowOnAvailable(String matchId) {
        Match match = getMatch(matchId);
        List<Score> done = scoresOf(match.getActiveCycleId()).stream().filter(Score::completed).toList();
        return MatchRules.followOnAvailable(formatOf(match), done);
    }

    // ---------------------------------------------------------------- simulator lease

    public boolean acquireSimulatorLease(String matchId, String owner, long ttlMs) {
        LocalDateTime now = LocalDateTime.now();
        return matchRepository.acquireSimulatorLease(matchId, owner, now, now.plus(ttlMs, ChronoUnit.MILLIS)) > 0;
    }

    public void releaseSimulatorLease(String matchId, String owner) {
        matchRepository.releaseSimulatorLease(matchId, owner);
    }

    // ---------------------------------------------------------------- match cycles

    /**
     * Makes sure the match has an active cycle. A match already in progress from before cycles existed becomes
     * cycle 1 (its rows are back-filled); older pre-lifecycle data is archived as an inactive cycle.
     */
    @Transactional
    public Match ensureActiveCycle(String matchId, MatchFormat defaultFormat) {
        Match match = lock(matchId);
        ensureCycle(match, defaultFormat);
        return match;
    }

    /**
     * Automatic restart: if the match has finished, archives it (already done at completion) and starts a
     * completely fresh cycle at 0/0. A no-op if another caller already did it, so only one cycle can be active.
     */
    @Transactional
    public Match startNewCycle(String matchId, MatchFormat format) {
        Match match = lock(matchId);
        if (!MatchStatus.valueOf(match.getStatus()).isFinished()) {
            return match;
        }
        createNextCycle(match, format);
        log.info("Match {} cycle {} ({}) created: {}", matchId, match.getCycleNumber(), format, match.getActiveCycleId());
        publish(match, "NEW_MATCH");
        return match;
    }

    /** Admin reset: the running cycle is archived as abandoned (history kept) and a fresh cycle starts. */
    @Transactional
    public void resetMatchData(String matchId, MatchFormat format) {
        Match match = lock(matchId);
        ensureCycle(match, format);

        MatchStatus status = MatchStatus.valueOf(match.getStatus());
        if (!status.isFinished()) {
            transition(match, MatchStatus.ABANDONED);
            match.setWinner(null);
            match.setResult("Match reset by admin");
            match.setCompletedAt(LocalDateTime.now());
            finalizeCycle(match);
        }
        createNextCycle(match, format);
        log.warn("Match {} reset by admin: new {} cycle {}", matchId, format, match.getActiveCycleId());
        publish(match, "MATCH_RESET");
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

    /** Updates innings totals after a delivery and publishes any resulting state event immediately. */
    public void afterDelivery(Match match, Ball ball) {
        afterDeliveryDeferringEvent(match, ball).ifPresent(publisher::publishEvent);
    }

    /**
     * Called by BallService inside the ball's transaction, after the ball is saved.
     * Returns any resulting state event so BallService can publish BallRecordedEvent first
     * and the state event second strictly after commit (once its DB connection is released).
     */
    public Optional<MatchStateChangedEvent> afterDeliveryDeferringEvent(Match match, Ball ball) {
        Innings innings = inningsRepository
                .findByMatchCycleIdAndInningsNumber(match.getActiveCycleId(), ball.getInnings())
                .orElseThrow(() -> new ResourceNotFoundException("Innings " + ball.getInnings() + " not found"));

        innings.setTotalRuns(innings.getTotalRuns() + ball.getRuns() + ball.getExtras());
        innings.setExtras(innings.getExtras() + ball.getExtras());
        if (Boolean.TRUE.equals(ball.getWicket())) {
            innings.setWickets(innings.getWickets() + 1);
        }
        if (Boolean.TRUE.equals(ball.getLegalDelivery())) {
            innings.setLegalBalls(innings.getLegalBalls() + 1);
        }
        return evaluateInningsEvent(match, innings);
    }

    // ---------------------------------------------------------------- transitions

    /** UPCOMING -> LIVE: records the toss and starts innings 1. */
    @Transactional
    public Match startMatch(String matchId, String tossWinner, String tossDecision) {
        Match match = lock(matchId);
        ensureCycle(match, formatOf(match));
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
        syncCycle(match);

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
        List<Score> done = scoresOf(match.getActiveCycleId()).stream().filter(Score::completed).toList();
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
        syncCycle(match);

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
        Innings innings = inningsRepository
                .findByMatchCycleIdAndInningsNumber(match.getActiveCycleId(), match.getCurrentInnings())
                .orElseThrow(() -> new ResourceNotFoundException("Current innings not found"));
        innings.setDeclared(true);
        evaluateInnings(match, innings);
    }

    /** Any unfinished state -> ABANDONED or NO_RESULT. The simulator then starts a new cycle by itself. */
    @Transactional
    public void abandonMatch(String matchId, boolean noResult) {
        Match match = lock(matchId);
        MatchStatus target = noResult ? MatchStatus.NO_RESULT : MatchStatus.ABANDONED;
        transition(match, target);
        match.setWinner(null);
        match.setResult(noResult ? "No result" : "Match abandoned");
        match.setCompletedAt(LocalDateTime.now());
        finalizeCycle(match);
        publish(match, target.name());
    }

    // ---------------------------------------------------------------- internals

    private void evaluateInnings(Match match, Innings innings) {
        evaluateInningsEvent(match, innings).ifPresent(publisher::publishEvent);
    }

    private Optional<MatchStateChangedEvent> evaluateInningsEvent(Match match, Innings innings) {
        MatchFormat format = formatOf(match);
        List<Score> scores = scoresOf(match.getActiveCycleId());
        Score current = scores.stream()
                .filter(s -> s.innings() == innings.getInningsNumber())
                .findFirst().orElseThrow();
        return MatchRules.inningsEnd(format, scores, current)
                .map(reason -> closeInningsEvent(match, innings, format, reason));
    }

    private MatchStateChangedEvent closeInningsEvent(Match match, Innings innings, MatchFormat format, EndReason reason) {
        innings.setCompleted(true);
        innings.setEndReason(reason.name());
        innings.setCompletedAt(LocalDateTime.now());

        List<Score> done = scoresOf(match.getActiveCycleId()).stream().filter(Score::completed).toList();
        Optional<Outcome> outcome = MatchRules.outcome(format, done, reason);

        if (outcome.isPresent()) {
            transition(match, MatchStatus.COMPLETED);
            match.setWinner(outcome.get().winner());
            match.setResult(outcome.get().text());
            match.setCompletedAt(LocalDateTime.now());
            match.setPlayerOfTheMatch(playerOfTheMatch(match.getActiveCycleId(), done, outcome.get().winner()));
            finalizeCycle(match);
            log.info("Match {} completed: {}", match.getId(), outcome.get().text());
            return stateEvent(match, "MATCH_COMPLETED");
        }

        transition(match, MatchStatus.INNINGS_BREAK);
        String next = MatchRules.nextBattingTeam(format, match.getTeamA(), match.getTeamB(), done, false);
        match.setTarget(MatchRules.chaseTarget(format, done, next, done.size() + 1));
        syncCycle(match);
        log.info("Match {} innings {} ended ({}): innings break", match.getId(), innings.getInningsNumber(), reason);
        return stateEvent(match, "INNINGS_BREAK");
    }

    // ----- cycles -----

    private void ensureCycle(Match match, MatchFormat defaultFormat) {
        if (match.getActiveCycleId() != null) {
            return;
        }
        String matchId = match.getId();
        long unscopedInnings = countUnscoped("Innings", matchId);
        boolean hasData = unscopedInnings + countUnscoped("Ball", matchId) > 0;

        if (hasData && unscopedInnings > 0 && match.getFormat() != null) {
            // A match from before cycles existed (in progress or finished) becomes cycle 1.
            MatchCycle cycle = newCycle(match, true);
            backfill(matchId, cycle.getId());
            match.setActiveCycleId(cycle.getId());
            match.setCycleNumber(cycle.getCycleNumber());
            log.info("Match {} adopted as cycle {} ({})", matchId, cycle.getCycleNumber(), match.getStatus());
            return;
        }

        if (hasData) {
            // Pre-lifecycle endless-innings data: preserved as an archived cycle, then start clean.
            MatchCycle legacy = newCycle(match, false);
            legacy.setStatus(MatchStatus.ABANDONED.name());
            legacy.setResult("Archived data from before match cycles");
            legacy.setCompletedAt(LocalDateTime.now());
            cycleRepository.saveAndFlush(legacy);
            backfill(matchId, legacy.getId());
            log.warn("Match {} legacy data archived as cycle {}", matchId, legacy.getCycleNumber());
        }

        match.resetToUpcoming(defaultFormat);
        MatchCycle fresh = newCycle(match, true);
        match.setActiveCycleId(fresh.getId());
        match.setCycleNumber(fresh.getCycleNumber());
    }

    private void createNextCycle(Match match, MatchFormat format) {
        cycleRepository.findByMatchIdAndActiveTrue(match.getId()).ifPresent(old -> {
            old.setActive(false);
            cycleRepository.saveAndFlush(old); // flush first: the partial unique index allows one active cycle
        });
        match.resetToUpcoming(format);
        MatchCycle cycle = newCycle(match, true);
        match.setActiveCycleId(cycle.getId());
        match.setCycleNumber(cycle.getCycleNumber());
    }

    private MatchCycle newCycle(Match match, boolean active) {
        long number = cycleRepository.maxCycleNumber(match.getId()) + 1;
        MatchCycle cycle = MatchCycle.builder()
                .id(UUID.randomUUID().toString())
                .matchId(match.getId())
                .cycleNumber(number)
                .active(active)
                .format(formatOf(match))
                .teamA(match.getTeamA())
                .teamB(match.getTeamB())
                .status(match.getStatus())
                .tossWinner(match.getTossWinner())
                .tossDecision(match.getTossDecision())
                .target(match.getTarget())
                .winner(match.getWinner())
                .result(match.getResult())
                .playerOfTheMatch(match.getPlayerOfTheMatch())
                .startedAt(match.getStartedAt())
                .completedAt(match.getCompletedAt())
                .build();
        return cycleRepository.saveAndFlush(cycle);
    }

    /** Copies the live match fields onto the active cycle row. */
    private void syncCycle(Match match) {
        if (match.getActiveCycleId() == null) {
            return;
        }
        cycleRepository.findById(match.getActiveCycleId()).ifPresent(c -> {
            c.setStatus(match.getStatus());
            c.setFormat(formatOf(match));
            c.setTossWinner(match.getTossWinner());
            c.setTossDecision(match.getTossDecision());
            c.setTarget(match.getTarget());
            c.setWinner(match.getWinner());
            c.setResult(match.getResult());
            c.setPlayerOfTheMatch(match.getPlayerOfTheMatch());
            c.setStartedAt(match.getStartedAt());
            c.setCompletedAt(match.getCompletedAt());
        });
    }

    /** Saves the result and a JSON snapshot of every innings scorecard on the cycle row. */
    private void finalizeCycle(Match match) {
        syncCycle(match);
        if (match.getActiveCycleId() == null) {
            return;
        }
        cycleRepository.findById(match.getActiveCycleId())
                .ifPresent(c -> c.setFinalScorecard(snapshotJson(match, c.getId())));
    }

    private String snapshotJson(Match match, String cycleId) {
        try {
            return objectMapper.writeValueAsString(scorecardService.getCycleScorecards(match, cycleId));
        } catch (Exception ex) {
            log.warn("Could not store the final scorecard of cycle {}: {}", cycleId, ex.getMessage());
            return null;
        }
    }

    private long countUnscoped(String entity, String matchId) {
        return entityManager
                .createQuery("select count(e) from " + entity + " e where e.matchId = :m and e.matchCycleId is null",
                        Long.class)
                .setParameter("m", matchId)
                .getSingleResult();
    }

    private void backfill(String matchId, String cycleId) {
        for (String entity : List.of("Ball", "Innings", "Prediction", "ChatMessage")) {
            entityManager
                    .createQuery("update " + entity + " e set e.matchCycleId = :c where e.matchId = :m and e.matchCycleId is null")
                    .setParameter("c", cycleId)
                    .setParameter("m", matchId)
                    .executeUpdate();
        }
    }

    // ----- helpers -----

    /** Best performer by a simple impact score, from the stored deliveries (winning side if there is one). */
    private String playerOfTheMatch(String cycleId, List<Score> done, String winner) {
        Map<String, Integer> points = new HashMap<>();
        Map<String, String> teamOf = new HashMap<>();

        for (Score s : done) {
            String bowlingTeam = done.stream().map(Score::team).filter(t -> !t.equals(s.team())).findFirst().orElse("");
            for (Ball b : ballRepository.findByMatchCycleIdAndInningsOrderBySeqAsc(cycleId, s.innings())) {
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
                .max(Map.Entry.<String, Integer>comparingByValue()
                        .thenComparing(Map.Entry.comparingByKey(Comparator.reverseOrder())))
                .map(Map.Entry::getKey)
                .orElse(null);
    }

    private void credit(Map<String, Integer> points, Map<String, String> teamOf, String team, String player, int value) {
        points.merge(player, value, Integer::sum);
        teamOf.putIfAbsent(player, team);
    }

    private List<Score> scoresOf(String cycleId) {
        return inningsRepository.findByMatchCycleIdOrderByInningsNumberAsc(cycleId).stream()
                .map(MatchLifecycleService::toScore).toList();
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
                .matchCycleId(match.getActiveCycleId())
                .inningsNumber(number)
                .battingTeam(batting)
                .bowlingTeam(bowling)
                .target(target)
                .startedAt(LocalDateTime.now())
                .build();
    }

    private MatchStateChangedEvent stateEvent(Match match, String event) {
        return new MatchStateChangedEvent(match.getId(), event, MatchStateChangedEvent.Snapshot.from(match));
    }

    private void publish(Match match, String event) {
        publisher.publishEvent(stateEvent(match, event));
    }

    private static Score toScore(Innings i) {
        return new Score(i.getInningsNumber(), i.getBattingTeam(), i.getTotalRuns(), i.getWickets(),
                i.getLegalBalls(), Boolean.TRUE.equals(i.getCompleted()), Boolean.TRUE.equals(i.getDeclared()),
                i.getTarget());
    }
}