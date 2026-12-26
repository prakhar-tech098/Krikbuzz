package com.krikbuzz.backend.prediction;

import com.krikbuzz.backend.ball.Ball;
import com.krikbuzz.backend.ball.BallRecordedEvent;
import com.krikbuzz.backend.ball.BallRepository;
import com.krikbuzz.backend.ball.BallRepository.OverRuns;
import com.krikbuzz.backend.entity.Match;
import com.krikbuzz.backend.entity.User;
import com.krikbuzz.backend.exception.ApiException;
import com.krikbuzz.backend.exception.ResourceNotFoundException;
import com.krikbuzz.backend.match.InningsRepository;
import com.krikbuzz.backend.match.MatchCycleResolver;
import com.krikbuzz.backend.match.MatchFormat;
import com.krikbuzz.backend.match.MatchLifecycleService;
import com.krikbuzz.backend.match.MatchStatus;
import com.krikbuzz.backend.repository.MatchRepository;
import com.krikbuzz.backend.repository.UserRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

@Service
public class PredictionService {

    private static final Logger log = LoggerFactory.getLogger(PredictionService.class);

    public static final int CORRECT_POINTS = 10;
    public static final int ADJACENT_POINTS = 3;

    private static final List<String> BUCKETS = List.of("0-5", "6-10", "11+");

    private final PredictionRepository predictionRepository;
    private final BallRepository ballRepository;
    private final InningsRepository inningsRepository;
    private final MatchRepository matchRepository;
    private final UserRepository userRepository;
    private final TransactionTemplate requiresNew;

    public PredictionService(PredictionRepository predictionRepository,
                             BallRepository ballRepository,
                             InningsRepository inningsRepository,
                             MatchRepository matchRepository,
                             UserRepository userRepository,
                             PlatformTransactionManager transactionManager) {
        this.predictionRepository = predictionRepository;
        this.ballRepository = ballRepository;
        this.inningsRepository = inningsRepository;
        this.matchRepository = matchRepository;
        this.userRepository = userRepository;
        this.requiresNew = new TransactionTemplate(transactionManager);
        this.requiresNew.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    }

    // ---------- submit / read ----------

    /**
     * Locks the match row (the same lock BallService.recordBall takes), so a prediction and the first
     * delivery of its over are strictly ordered. Predictions always belong to the ACTIVE match cycle.
     */
    @Transactional
    public PredictionResponse submit(String matchId, String email, PredictionRequest request) {
        int innings = request.innings();
        int over = request.over();
        String bucket = request.bucket();

        User user = findUser(email);

        Match match = matchRepository.findByIdForUpdate(matchId)
                .orElseThrow(() -> new ResourceNotFoundException("Match not found: " + matchId));
        String cycleId = match.getActiveCycleId();
        if (cycleId == null) {
            throw new ApiException(HttpStatus.CONFLICT, "No match is active yet");
        }
        MatchFormat format = MatchLifecycleService.formatOf(match);
        MatchStatus status = MatchStatus.valueOf(match.getStatus());

        Integer oversLimit = format.oversPerInnings();
        if (!BUCKETS.contains(bucket) || over < 0 || (oversLimit != null && over >= oversLimit)) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "Invalid over or bucket");
        }

        int openInnings;
        if (status == MatchStatus.UPCOMING) {
            openInnings = 1;
        } else if (status == MatchStatus.LIVE) {
            openInnings = match.getCurrentInnings();
        } else if (status == MatchStatus.INNINGS_BREAK) {
            openInnings = match.getCurrentInnings() + 1;
        } else {
            throw new ApiException(HttpStatus.CONFLICT, "Predictions are closed: the match is " + status);
        }
        if (openInnings > format.maxInnings()) {
            throw new ApiException(HttpStatus.CONFLICT, "Predictions are closed: no innings left to play");
        }
        if (innings != openInnings) {
            throw new ApiException(HttpStatus.CONFLICT, "Predictions are only open for innings " + openInnings);
        }

        if (ballRepository.existsByMatchCycleIdAndInningsAndOverNumberGreaterThanEqual(cycleId, innings, over)) {
            throw new ApiException(HttpStatus.CONFLICT, "Predictions are closed: this over has already started");
        }

        if (predictionRepository.existsByUser_IdAndMatchCycleIdAndInningsAndOverNumber(
                user.getId(), cycleId, innings, over)) {
            throw new ApiException(HttpStatus.CONFLICT, "You have already predicted this over");
        }

        Prediction prediction = Prediction.builder()
                .user(user)
                .matchId(matchId)
                .matchCycleId(cycleId)
                .innings(innings)
                .overNumber(over)
                .bucket(bucket)
                .build();

        try {
            return PredictionResponse.from(predictionRepository.saveAndFlush(prediction));
        } catch (DataIntegrityViolationException ex) {
            throw new ApiException(HttpStatus.CONFLICT, "You have already predicted this over");
        }
    }

    /** The caller's predictions for the ACTIVE match cycle only. */
    @Transactional(readOnly = true)
    public List<PredictionResponse> getMyPredictions(String matchId, String email) {
        Match match = matchRepository.findById(matchId)
                .orElseThrow(() -> new ResourceNotFoundException("Match not found: " + matchId));
        User user = findUser(email);
        String cycleId = match.getActiveCycleId() == null ? MatchCycleResolver.NO_CYCLE : match.getActiveCycleId();
        return predictionRepository.findByUser_IdAndMatchCycleIdOrderByInningsAscOverNumberAsc(user.getId(), cycleId)
                .stream()
                .map(PredictionResponse::from)
                .toList();
    }

    // ---------- automatic scoring ----------

    /**
     * Runs after the ball's own transaction has committed, in a separate transaction, so a scoring failure
     * can never affect ball persistence. Any over missed here is caught up when a later over completes.
     */
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT, fallbackExecution = true)
    public void onBallRecorded(BallRecordedEvent event) {
        Ball ball = event.ball();
        try {
            requiresNew.executeWithoutResult(status -> {
                if (isOverCompleted(ball)) {
                    scorePending(ball.getMatchCycleId(), ball.getInnings(), ball.getOverNumber());
                }
            });
        } catch (Exception ex) {
            log.error("Prediction scoring failed for cycle {} innings {} over {}; will retry on next completed over",
                    ball.getMatchCycleId(), ball.getInnings(), ball.getOverNumber(), ex);
        }
    }

    /** An over is complete on its 6th legal delivery, or when the innings ends during it. */
    private boolean isOverCompleted(Ball ball) {
        if (Boolean.TRUE.equals(ball.getLegalDelivery()) && ball.getBallNumber() == 6) {
            return true;
        }
        return inningsRepository.findByMatchCycleIdAndInningsNumber(ball.getMatchCycleId(), ball.getInnings())
                .map(i -> Boolean.TRUE.equals(i.getCompleted()))
                .orElse(false);
    }

    /** Must run inside a transaction. Idempotent: only PENDING rows of ONE cycle are touched, and they are row-locked. */
    private void scorePending(String cycleId, int innings, int completedOver) {
        List<Prediction> pending = predictionRepository.findForScoring(
                cycleId, innings, completedOver, Prediction.Status.PENDING);
        if (pending.isEmpty()) {
            return;
        }

        Set<Integer> overs = pending.stream().map(Prediction::getOverNumber).collect(Collectors.toSet());
        Map<Integer, Long> runsByOver = new HashMap<>();
        for (OverRuns row : ballRepository.runsByOver(cycleId, innings, overs)) {
            runsByOver.put(row.getOverNumber(), row.getTotalRuns().longValue());
        }

        for (Prediction prediction : pending) {
            Long actualRuns = runsByOver.get(prediction.getOverNumber());
            if (actualRuns == null) {
                continue; // over never bowled; stays PENDING
            }
            prediction.setPoints(pointsFor(prediction.getBucket(), bucketOf(actualRuns)));
            prediction.setStatus(Prediction.Status.SCORED);
        }
        log.info("Scored {} prediction(s) for cycle {} innings {} up to over {}",
                pending.size(), cycleId, innings, completedOver);
    }

    static String bucketOf(long runs) {
        if (runs <= 5) {
            return "0-5";
        }
        if (runs <= 10) {
            return "6-10";
        }
        return "11+";
    }

    static int pointsFor(String predicted, String actual) {
        int distance = Math.abs(BUCKETS.indexOf(predicted) - BUCKETS.indexOf(actual));
        return switch (distance) {
            case 0 -> CORRECT_POINTS;
            case 1 -> ADJACENT_POINTS;
            default -> 0;
        };
    }

    private User findUser(String email) {
        return userRepository.findByEmail(email)
                .orElseThrow(() -> new ApiException(HttpStatus.UNAUTHORIZED, "Authenticated user no longer exists"));
    }
}