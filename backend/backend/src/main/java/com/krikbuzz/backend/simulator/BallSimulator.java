package com.krikbuzz.backend.simulator;

import com.krikbuzz.backend.ball.Ball;
import com.krikbuzz.backend.ball.BallService;
import com.krikbuzz.backend.ball.BallService.NewBall;
import com.krikbuzz.backend.service.MatchService;
import com.krikbuzz.backend.simulator.BallGenerator.InningsState;
import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;

@Component
public class BallSimulator {

    private static final Logger log = LoggerFactory.getLogger(BallSimulator.class);

    private final BallService ballService;
    private final BallGenerator generator;
    private final MatchService matchService;
    private final boolean enabled;
    private final String matchId;
    private final long minDelayMs;
    private final long maxDelayMs;

    private final ScheduledExecutorService executor = Executors.newSingleThreadScheduledExecutor(runnable -> {
        Thread thread = new Thread(runnable, "ball-simulator");
        thread.setDaemon(true);
        return thread;
    });

    // Accessed only from the simulator thread
    private InningsState state;
    private volatile boolean running;

    public BallSimulator(BallService ballService,
                         BallGenerator generator,
                         MatchService matchService,
                         @Value("${simulator.enabled:true}") boolean enabled,
                         @Value("${simulator.match-id:demo}") String matchId,
                         @Value("${simulator.min-delay-ms:2000}") long minDelayMs,
                         @Value("${simulator.max-delay-ms:3000}") long maxDelayMs) {
        this.ballService = ballService;
        this.generator = generator;
        this.matchService = matchService;
        this.enabled = enabled;
        this.matchId = matchId;
        this.minDelayMs = minDelayMs;
        this.maxDelayMs = Math.max(minDelayMs, maxDelayMs);
    }

    @EventListener(ApplicationReadyEvent.class)
    public void start() {
        if (!enabled) {
            log.info("Ball simulator disabled");
            return;
        }
        running = true;
        log.info("Ball simulator starting for match '{}'", matchId);
        schedule(1000);
    }

    @PreDestroy
    public void stop() {
        running = false;
        executor.shutdownNow();
    }

    private void tick() {
        if (!running) {
            return;
        }
        try {
            if (state == null) {
                state = initState();
            }
            generateOne();
        } catch (Exception ex) {
            log.error("Simulator tick failed; state will be restored from the database", ex);
            state = null;
        } finally {
            schedule(minDelayMs + ThreadLocalRandom.current().nextLong(maxDelayMs - minDelayMs + 1));
        }
    }

    private InningsState initState() {
        if (MatchService.DEMO_MATCH_ID.equals(matchId)) {
            try {
                matchService.initDemoMatch();
            } catch (RuntimeException ex) {
                log.debug("Demo match initialisation raced with another initialiser: {}", ex.getMessage());
            }
        }

        Integer latest = ballService.getLatestInnings(matchId);
        if (latest == null) {
            return generator.newInnings(1);
        }
        List<Ball> balls = ballService.getInningsBalls(matchId, latest);
        InningsState restored = generator.restore(latest, balls);
        return generator.isComplete(restored) ? generator.newInnings(latest + 1) : restored;
    }

    private void generateOne() {
        NewBall delivery = generator.generate(matchId, state);
        Ball saved = ballService.recordBall(delivery);
        generator.apply(state, delivery.runs(), delivery.extras(), delivery.extraType(),
                delivery.wicket(), delivery.legalDelivery());

        if (generator.isComplete(state)) {
            log.info("Innings {} complete at seq {}", state.innings(), saved.getSeq());
            state = generator.newInnings(state.innings() + 1);
        }
    }

    private void schedule(long delayMs) {
        try {
            executor.schedule(this::tick, delayMs, TimeUnit.MILLISECONDS);
        } catch (RejectedExecutionException ex) {
            log.debug("Simulator executor shut down");
        }
    }
}