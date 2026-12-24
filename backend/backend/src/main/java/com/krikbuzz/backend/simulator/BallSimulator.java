package com.krikbuzz.backend.simulator;

import com.krikbuzz.backend.ball.Ball;
import com.krikbuzz.backend.ball.BallService;
import com.krikbuzz.backend.ball.BallService.NewBall;
import com.krikbuzz.backend.entity.Match;
import com.krikbuzz.backend.exception.ApiException;
import com.krikbuzz.backend.match.Innings;
import com.krikbuzz.backend.match.MatchFormat;
import com.krikbuzz.backend.match.MatchLifecycleService;
import com.krikbuzz.backend.match.MatchRules.Score;
import com.krikbuzz.backend.match.MatchStateChangedEvent;
import com.krikbuzz.backend.match.MatchStatus;
import com.krikbuzz.backend.service.MatchService;
import com.krikbuzz.backend.simulator.BallGenerator.InningsState;
import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

@Component
public class BallSimulator {

    private static final Logger log = LoggerFactory.getLogger(BallSimulator.class);

    private final BallService ballService;
    private final BallGenerator generator;
    private final MatchService matchService;
    private final MatchLifecycleService lifecycle;
    private final boolean enabled;
    private final String matchId;
    private final MatchFormat format;
    private final long minDelayMs;
    private final long maxDelayMs;
    private final long inningsBreakMs;
    private final boolean resetLegacyData;

    private final ScheduledExecutorService executor = Executors.newSingleThreadScheduledExecutor(runnable -> {
        Thread thread = new Thread(runnable, "ball-simulator");
        thread.setDaemon(true);
        return thread;
    });

    private final AtomicBoolean loopActive = new AtomicBoolean(false);
    private volatile InningsState state;
    private volatile boolean running;
    private volatile SimulatorSpeed speed;
    private boolean initialised;

    public BallSimulator(BallService ballService,
                         BallGenerator generator,
                         MatchService matchService,
                         MatchLifecycleService lifecycle,
                         @Value("${simulator.enabled:true}") boolean enabled,
                         @Value("${simulator.match-id:demo}") String matchId,
                         @Value("${simulator.format:T20}") String format,
                         @Value("${simulator.speed:NORMAL}") String speed,
                         @Value("${simulator.min-delay-ms:2000}") long minDelayMs,
                         @Value("${simulator.max-delay-ms:3000}") long maxDelayMs,
                         @Value("${simulator.innings-break-seconds:15}") long inningsBreakSeconds,
                         @Value("${simulator.reset-legacy-data:true}") boolean resetLegacyData) {
        this.ballService = ballService;
        this.generator = generator;
        this.matchService = matchService;
        this.lifecycle = lifecycle;
        this.enabled = enabled;
        this.matchId = matchId;
        this.format = MatchFormat.valueOf(format.trim().toUpperCase(Locale.ROOT));
        this.speed = SimulatorSpeed.valueOf(speed.trim().toUpperCase(Locale.ROOT));
        this.minDelayMs = minDelayMs;
        this.maxDelayMs = Math.max(minDelayMs, maxDelayMs);
        this.inningsBreakMs = TimeUnit.SECONDS.toMillis(inningsBreakSeconds);
        this.resetLegacyData = resetLegacyData;
    }

    // ---------------------------------------------------------------- admin accessors

    public String matchId() {
        return matchId;
    }

    public boolean isEnabled() {
        return enabled;
    }

    /** True while the loop is scheduled (false once the match has finished). */
    public boolean isRunning() {
        return loopActive.get();
    }

    public SimulatorSpeed getSpeed() {
        return speed;
    }

    public void setSpeed(SimulatorSpeed speed) {
        this.speed = speed;
        log.info("Simulator speed set to {}", speed);
    }

    private long scaled(long ms) {
        return Math.max(20, ms / speed.factor());
    }

    // ---------------------------------------------------------------- lifecycle

    @EventListener(ApplicationReadyEvent.class)
    public void start() {
        if (!enabled) {
            log.info("Ball simulator disabled");
            return;
        }
        running = true;
        log.info("Ball simulator starting for match '{}' ({}, speed {})", matchId, format, speed);
        activate(1000);
    }

    /** After an admin reset the loop (which stopped when the match finished) starts again. */
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT, fallbackExecution = true)
    public void onMatchStateChanged(MatchStateChangedEvent event) {
        if (enabled && matchId.equals(event.matchId()) && "MATCH_RESET".equals(event.event())) {
            state = null;
            running = true;
            activate(1000);
        }
    }

    @PreDestroy
    public void stop() {
        running = false;
        executor.shutdownNow();
    }

    // ---------------------------------------------------------------- loop

    private void activate(long delayMs) {
        if (loopActive.compareAndSet(false, true)) {
            schedule(delayMs);
        }
    }

    private void schedule(long delayMs) {
        try {
            executor.schedule(this::tick, delayMs, TimeUnit.MILLISECONDS);
        } catch (RejectedExecutionException ex) {
            loopActive.set(false);
        }
    }

    private void tick() {
        if (!running) {
            loopActive.set(false);
            return;
        }

        boolean keepRunning = true;
        long nextDelay = scaled(minDelayMs + ThreadLocalRandom.current().nextLong(maxDelayMs - minDelayMs + 1));
        try {
            ensureReady();
            Match match = lifecycle.getMatch(matchId);
            if (Boolean.FALSE.equals(match.getSimulated())) {
                log.warn("Match {} is not a simulated match; simulator stopping", matchId);
                keepRunning = false;
            } else {
                switch (MatchStatus.valueOf(match.getStatus())) {
                    case UPCOMING -> {
                        startMatch(match);
                        nextDelay = scaled(2500);
                    }
                    case LIVE -> deliver(match);
                    case INNINGS_BREAK -> {
                        maybeStartNextInnings(match);
                        nextDelay = scaled(1000);
                    }
                    default -> {
                        log.info("Match {} is {}; simulator stopped (no more deliveries will be generated)",
                                matchId, match.getStatus());
                        keepRunning = false;
                    }
                }
            }
        } catch (Exception ex) {
            log.error("Simulator tick failed; state will be rebuilt from the database", ex);
            state = null;
            nextDelay = 3000;
        }

        if (keepRunning && running) {
            schedule(nextDelay);
        } else {
            loopActive.set(false);
        }
    }

    // ---------------------------------------------------------------- steps

    private void ensureReady() {
        if (initialised) {
            return;
        }
        if (MatchService.DEMO_MATCH_ID.equals(matchId)) {
            try {
                matchService.initDemoMatch();
            } catch (RuntimeException ex) {
                log.debug("Demo match initialisation raced with another initialiser: {}", ex.getMessage());
            }
        }
        if (lifecycle.isLegacy(matchId)) {
            if (!resetLegacyData) {
                throw new IllegalStateException("Match " + matchId + " holds pre-lifecycle data. "
                        + "Run the migration SQL or set simulator.reset-legacy-data=true");
            }
            log.warn("Match {} contains legacy endless-innings data; resetting it to a fresh {} match", matchId, format);
            lifecycle.resetMatchData(matchId, format);
        }
        initialised = true;
    }

    private void startMatch(Match match) {
        ThreadLocalRandom rnd = ThreadLocalRandom.current();
        String tossWinner = rnd.nextBoolean() ? match.getTeamA() : match.getTeamB();
        String decision = rnd.nextInt(100) < 60 ? "BAT" : "BOWL";
        lifecycle.startMatch(matchId, tossWinner, decision);
        state = null;
    }

    private void deliver(Match match) {
        int current = match.getCurrentInnings();
        if (state == null || state.innings() != current) {
            state = restoreState(match, current);
        }

        NewBall delivery = generator.generate(matchId, state);
        ballService.recordBall(delivery); // rejects the ball unless the match is LIVE in this innings
        generator.apply(state, delivery.runs(), delivery.extras(), delivery.extraType(),
                delivery.wicket(), delivery.legalDelivery());

        if (MatchLifecycleService.formatOf(match) == MatchFormat.TEST
                && delivery.legalDelivery() && state.legalBalls() % 6 == 0) {
            maybeDeclare();
        }
    }

    private InningsState restoreState(Match match, int inningsNumber) {
        Innings innings = lifecycle.getInnings(matchId, inningsNumber)
                .orElseThrow(() -> new IllegalStateException("Innings " + inningsNumber + " missing"));
        List<Ball> balls = ballService.getInningsBalls(matchId, inningsNumber);
        return generator.restore(inningsNumber, innings.getBattingTeam(), innings.getBowlingTeam(),
                MatchLifecycleService.formatOf(match), innings.getTarget(), balls);
    }

    private void maybeStartNextInnings(Match match) {
        Innings last = lifecycle.getInnings(matchId, match.getCurrentInnings()).orElseThrow();
        LocalDateTime finished = last.getCompletedAt() != null ? last.getCompletedAt() : LocalDateTime.now();
        if (Duration.between(finished, LocalDateTime.now()).toMillis() < scaled(inningsBreakMs)) {
            return;
        }
        boolean followOn = lifecycle.isFollowOnAvailable(matchId) && ThreadLocalRandom.current().nextBoolean();
        lifecycle.startNextInnings(matchId, followOn);
        state = null;
    }

    /** Test cricket only: declare once the side is far enough ahead (checked at the end of an over). */
    private void maybeDeclare() {
        if (state.wickets() < 5 || state.innings() >= MatchFormat.TEST.maxInnings()) {
            return;
        }
        List<Score> scores = lifecycle.scores(matchId);
        int own = scores.stream().filter(s -> s.team().equals(state.battingTeam())).mapToInt(Score::runs).sum();
        int opponent = scores.stream().filter(s -> !s.team().equals(state.battingTeam())).mapToInt(Score::runs).sum();
        int lead = own - opponent;

        boolean eligible = (state.innings() == 1 && state.runs() >= 450)
                || (state.innings() == 3 && lead >= 300);
        if (eligible && ThreadLocalRandom.current().nextInt(100) < 20) {
            try {
                lifecycle.declareInnings(matchId);
            } catch (ApiException ex) {
                log.debug("Declaration skipped: {}", ex.getMessage());
            }
        }
    }
}