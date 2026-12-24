package com.krikbuzz.backend.prediction;

import com.krikbuzz.backend.ball.Ball;
import com.krikbuzz.backend.ball.BallRecordedEvent;
import com.krikbuzz.backend.ball.BallRepository;
import com.krikbuzz.backend.ball.BallRepository.InningsTotals;
import com.krikbuzz.backend.ball.BallRepository.OverRuns;
import com.krikbuzz.backend.entity.User;
import com.krikbuzz.backend.exception.ApiException;
import com.krikbuzz.backend.exception.ResourceNotFoundException;
import com.krikbuzz.backend.repository.MatchRepository;
import com.krikbuzz.backend.repository.UserRepository;
import com.krikbuzz.backend.simulator.BallGenerator;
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
    private static final int OVERS_PER_INNINGS = BallGenerator.MAX_LEGAL_BALLS / 6;

    private final PredictionRepository predictionRepository;
    private final BallRepository ballRepository;
    private final MatchRepository matchRepository;
    private final UserRepository userRepository;
    private final TransactionTemplate requiresNew;

    public PredictionService(PredictionRepository predictionRepository,
                             BallRepository ballRepository,
                             MatchRepository matchRepository,
                             UserRepository userRepository,
                             PlatformTransactionManager transactionManager) {
        this.predictionRepository = predictionRepository;
        this.ballRepository = ballRepository;
        this.matchRepository = matchRepository;
        this.userRepository = userRepository;
        this.requiresNew = new TransactionTemplate(transactionManager);
        this.requiresNew.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    }

    // ---------- submit / read ----------

    /**
     * Locks the match row (the same lock BallService.recordBall takes), so a prediction and the first
     * delivery of its over are strictly ordered: either the ball is already committed (rejected) or the
     * prediction commits first.
     */
    @Transactional
    public PredictionResponse submit(String matchId, String email, PredictionRequest request) {
        int innings = request.innings();
        int over = request.over();
        String bucket = request.bucket();

        if (over < 0 || over >= OVERS_PER_INNINGS || !BUCKETS.contains(bucket)) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "Invalid over or bucket");
        }

        User user = findUser(email);

        matchRepository.findByIdForUpdate(matchId)
                .orElseThrow(() -> new ResourceNotFoundException("Match not found: " + matchId));

        int current = currentInnings(matchId);
        if (innings != current) {
            throw new ApiException(HttpStatus.CONFLICT, "Predictions are only open for innings " + current);
        }

        if (ballRepository.existsByMatchIdAndInningsAndOverNumberGreaterThanEqual(matchId, innings, over)) {
            throw new ApiException(HttpStatus.CONFLICT, "Predictions are closed: this over has already started");
        }

        if (predictionRepository.existsByUser_IdAndMatchIdAndInningsAndOverNumber(
                user.getId(), matchId, innings, over)) {
            throw new ApiException(HttpStatus.CONFLICT, "You have already predicted this over");
        }

        Prediction prediction = Prediction.builder()
                .user(user)
                .matchId(matchId)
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

    @Transactional(readOnly = true)
    public List<PredictionResponse> getMyPredictions(String matchId, String email) {
        if (!matchRepository.existsById(matchId)) {
            throw new ResourceNotFoundException("Match not found: " + matchId);
        }
        User user = findUser(email);
        return predictionRepository.findByUser_IdAndMatchIdOrderByInningsAscOverNumberAsc(user.getId(), matchId)
                .stream()
                .map(PredictionResponse::from)
                .toList();
    }

    // ---------- automatic scoring ----------

    /**
     * Runs after the ball's own transaction has committed. Scoring happens in a separate transaction so a
     * scoring failure can never affect ball persistence; any over missed here is caught up the next time
     * a later over completes (scoring always covers every pending over up to the completed one).
     */
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT, fallbackExecution = true)
    public void onBallRecorded(BallRecordedEvent event) {
        Ball ball = event.ball();
        try {
            requiresNew.executeWithoutResult(status -> {
                if (isOverCompleted(ball)) {
                    scorePending(ball.getMatchId(), ball.getInnings(), ball.getOverNumber());
                }
            });
        } catch (Exception ex) {
            log.error("Prediction scoring failed for match {} innings {} over {}; will retry on next completed over",
                    ball.getMatchId(), ball.getInnings(), ball.getOverNumber(), ex);
        }
    }

    /** An over is complete on its 6th legal delivery, or when the innings ends (all out) during it. */
    private boolean isOverCompleted(Ball ball) {
        if (Boolean.TRUE.equals(ball.getLegalDelivery()) && ball.getBallNumber() == 6) {
            return true;
        }
        if (Boolean.TRUE.equals(ball.getWicket())) {
            InningsTotals totals = ballRepository.totals(ball.getMatchId(), ball.getInnings());
            return totals.getWickets().intValue() >= BallGenerator.MAX_WICKETS;
        }
        return false;
    }

    /** Must run inside a transaction. Idempotent: only PENDING rows are touched, and they are row-locked. */
    private void scorePending(String matchId, int innings, int completedOver) {
        List<Prediction> pending = predictionRepository.findForScoring(
                matchId, innings, completedOver, Prediction.Status.PENDING);
        if (pending.isEmpty()) {
            return;
        }

        Set<Integer> overs = pending.stream().map(Prediction::getOverNumber).collect(Collectors.toSet());
        Map<Integer, Long> runsByOver = new HashMap<>();
        for (OverRuns row : ballRepository.runsByOver(matchId, innings, overs)) {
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
        log.info("Scored {} prediction(s) for match {} innings {} up to over {}",
                pending.size(), matchId, innings, completedOver);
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

    // ---------- helpers ----------

    /** The innings predictions are open for: the latest innings, or the next one if the latest has ended. */
    private int currentInnings(String matchId) {
        Integer latest = ballRepository.findMaxInnings(matchId);
        if (latest == null) {
            return 1;
        }
        InningsTotals totals = ballRepository.totals(matchId, latest);
        boolean complete = totals.getWickets().intValue() >= BallGenerator.MAX_WICKETS
                || totals.getLegalBalls().intValue() >= BallGenerator.MAX_LEGAL_BALLS;
        return complete ? latest + 1 : latest;
    }

    private User findUser(String email) {
        return userRepository.findByEmail(email)
                .orElseThrow(() -> new ApiException(HttpStatus.UNAUTHORIZED, "Authenticated user no longer exists"));
    }
}