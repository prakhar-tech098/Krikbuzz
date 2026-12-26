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
import java.time.ZoneId;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.UUID;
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
    private final long restartDelayMinMs;
    private final long restartDelayMaxMs;
    private final long leaseTtlMs;

    /** Identifies this JVM in the simulator lease, so two instances can never drive the same match. */
    private final String instanceId = UUID.randomUUID().toString();

    private final ScheduledExecutorService executor = Executors.newSingleThreadScheduledExecutor(runnable -> {
        Thread thread = new Thread(runnable, "ball-simulator");
        thread.setDaemon(true);
        return thread;
    });

    private final AtomicBoolean loopActive = new AtomicBoolean(false);
    private volatile InningsState state;
    private volatile String stateCycleId;
    private volatile boolean running;
    private volatile SimulatorSpeed speed;
    private boolean initialised;
    private String restartCycleId;
    private long restartAtMillis;

    public BallSimulator(BallService ballService,
                         BallGenerator generator,
                         MatchService matchService,
                         MatchLifecycleService lifecycle,
                         @Value("${simulator.enabled:true}") boolean enabled,
                         @Value("${simulator.match-id:demo}") String matchId,
                         @Value("${simulator.format:T20}") String format,
                         @Value("${simulator.speed:NORMAL}") String speed,
                         @Value("${simulator.min-delay-ms:1500}") long minDelayMs,
                         @Value("${simulator.max-delay-ms:2500}") long maxDelayMs,
                         @Value("${simulator.innings-break-seconds:2}") long inningsBreakSeconds,
                         @Value("${simulator.restart-delay-min-ms:2000}") long restartDelayMinMs,
                         @Value("${simulator.restart-delay-max-ms:5000}") long restartDelayMaxMs,
                         @Value("${simulator.lease-ttl-ms:8000}") long leaseTtlMs) {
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
        this.restartDelayMinMs = restartDelayMinMs;
        this.restartDelayMaxMs = Math.max(restartDelayMinMs, restartDelayMaxMs);
        this.leaseTtlMs = leaseTtlMs;
    }

    // ---------------------------------------------------------------- admin accessors

    public String matchId() {
        return matchId;
    }

    public boolean isEnabled() {
        return enabled;
    }

    /** True while the loop is scheduled (it only stops when the application stops). */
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
        log.info("Ball simulator starting for match '{}' ({}, speed {}, instance {})",
                matchId, format, speed, instanceId);
        activate(500);
    }

    /** A new cycle (automatic restart or admin reset): drop the in-memory innings state of the old one. */
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT, fallbackExecution = true)
    public void onMatchStateChanged(MatchStateChangedEvent event) {
        if (enabled && matchId.equals(event.matchId())
                && ("MATCH_RESET".equals(event.event()) || "NEW_MATCH".equals(event.event()))) {
            state = null;
            stateCycleId = null;
            restartCycleId = null;
            running = true;
            activate(500);
        }
    }

    @PreDestroy
    public void stop() {
        running = false;
        executor.shutdownNow();
        try {
            lifecycle.releaseSimulatorLease(matchId, instanceId);
        } catch (RuntimeException ex) {
            log.debug("Could not release the simulator lease: {}", ex.getMessage());
        }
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

        long startedNanos = System.nanoTime();
        boolean keepRunning = true;
        long nextDelay = scaled(minDelayMs + ThreadLocalRandom.current().nextLong(maxDelayMs - minDelayMs + 1));
        try {
            if (!lifecycle.acquireSimulatorLease(matchId, instanceId, leaseTtlMs)) {
                nextDelay = 1000; // another live instance drives this match
            } else {
                ensureReady();
                Match match = lifecycle.getMatch(matchId);
                if (Boolean.FALSE.equals(match.getSimulated())) {
                    log.warn("Match {} is not a simulated match; simulator stopping", matchId);
                    keepRunning = false;
                } else {
                    switch (MatchStatus.valueOf(match.getStatus())) {
                        case UPCOMING -> {
                            startMatch(match);
                            nextDelay = scaled(500);
                        }
                        case LIVE -> deliver(match);
                        case INNINGS_BREAK -> {
                            maybeStartNextInnings(match);
                            nextDelay = scaled(500);
                        }
                        case COMPLETED, ABANDONED, NO_RESULT -> {
                            maybeRestart(match);
                            nextDelay = 250;
                        }
                    }
                }
            }
        } catch (Exception ex) {
            log.error("Simulator tick failed; state will be rebuilt from the database", ex);
            state = null;
            stateCycleId = null;
            nextDelay = 2000;
        }

        if (keepRunning && running) {
            long elapsedMs = (System.nanoTime() - startedNanos) / 1_000_000;
            schedule(Math.max(10, nextDelay - elapsedMs));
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
        lifecycle.ensureActiveCycle(matchId, format);
        initialised = true;
    }

    private void startMatch(Match match) {
        ThreadLocalRandom rnd = ThreadLocalRandom.current();
        String tossWinner = rnd.nextBoolean() ? match.getTeamA() : match.getTeamB();
        String decision = rnd.nextInt(100) < 60 ? "BAT" : "BOWL";
        lifecycle.startMatch(matchId, tossWinner, decision);
        state = null;
        stateCycleId = null;
    }

    private void deliver(Match match) {
        int current = match.getCurrentInnings();
        String cycleId = match.getActiveCycleId();
        if (state == null || state.innings() != current || !Objects.equals(cycleId, stateCycleId)) {
            state = restoreState(match, current);
            stateCycleId = cycleId;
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
        stateCycleId = null;
    }

    /**
     * The match is over: start a completely new cycle 2-5 seconds after it finished (immediately if the
     * application was down for longer). Keeps the format of the match that just ended.
     */
    private void maybeRestart(Match match) {
        String cycleId = match.getActiveCycleId();
        long now = System.currentTimeMillis();
        if (!Objects.equals(cycleId, restartCycleId)) {
            restartCycleId = cycleId;
            long completed = match.getCompletedAt() == null
                    ? now
                    : match.getCompletedAt().atZone(ZoneId.systemDefault()).toInstant().toEpochMilli();
            restartAtMillis = RestartPolicy.dueAt(completed, now,
                    RestartPolicy.randomDelayMs(restartDelayMinMs, restartDelayMaxMs));
        }
        if (now >= restartAtMillis) {
            lifecycle.startNewCycle(matchId, MatchLifecycleService.formatOf(match));
            state = null;
            stateCycleId = null;
            restartCycleId = null;
        }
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