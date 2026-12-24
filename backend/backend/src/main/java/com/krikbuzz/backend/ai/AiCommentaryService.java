package com.krikbuzz.backend.ai;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.krikbuzz.backend.ball.Ball;
import com.krikbuzz.backend.ball.BallRecordedEvent;
import com.krikbuzz.backend.ball.BallRepository;
import com.krikbuzz.backend.websocket.WebSocketSessionManager;
import com.krikbuzz.backend.websocket.WebSocketSessionManager.ClientSession;
import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.TextMessage;

import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

/**
 * Generates one-line commentary per ball on a separate bounded thread pool. It is triggered after the
 * ball's transaction commits, so ball persistence and the ball broadcast are never delayed by Gemini.
 * The result is stored with a compare-and-set update (no duplicates) and pushed as a "commentary" frame.
 */
@Service
public class AiCommentaryService {

    private static final Logger log = LoggerFactory.getLogger(AiCommentaryService.class);

    private static final String SYSTEM_INSTRUCTION = """
            You are a cricket commentator. Write exactly ONE short line (at most 20 words) describing ONLY \
            the single delivery in the data. Use only the player names and numbers given. Do not mention \
            scores, totals, averages, milestones, records, teams or anything that is not in the data. \
            No emojis, no hashtags, no quotation marks. Output the line and nothing else.""";

    private final GeminiClient gemini;
    private final BallRepository ballRepository;
    private final WebSocketSessionManager sessionManager;
    private final ObjectMapper objectMapper;
    private final boolean enabled;

    private final Set<Long> inFlight = ConcurrentHashMap.newKeySet();

    private final ThreadPoolExecutor executor = new ThreadPoolExecutor(
            2, 4, 30, TimeUnit.SECONDS,
            new ArrayBlockingQueue<>(200),
            runnable -> {
                Thread thread = new Thread(runnable, "ai-commentary");
                thread.setDaemon(true);
                return thread;
            });

    public AiCommentaryService(GeminiClient gemini,
                               BallRepository ballRepository,
                               WebSocketSessionManager sessionManager,
                               ObjectMapper objectMapper,
                               @Value("${ai.commentary.enabled:true}") boolean enabled) {
        this.gemini = gemini;
        this.ballRepository = ballRepository;
        this.sessionManager = sessionManager;
        this.objectMapper = objectMapper;
        this.enabled = enabled;
    }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT, fallbackExecution = true)
    public void onBallRecorded(BallRecordedEvent event) {
        Ball ball = event.ball();
        if (!enabled || ball.getAiCommentary() != null || !inFlight.add(ball.getId())) {
            return;
        }
        try {
            executor.execute(() -> generateAndStore(ball));
        } catch (RejectedExecutionException ex) {
            inFlight.remove(ball.getId());
            log.warn("Commentary queue full; ball {} keeps its base commentary", ball.getSeq());
        }
    }

    @PreDestroy
    public void shutdown() {
        executor.shutdownNow();
    }

    private void generateAndStore(Ball ball) {
        try {
            String text = gemini.generate(SYSTEM_INSTRUCTION, buildPrompt(ball), 80, 0.7)
                    .filter(response -> !response.safetyBlocked())
                    .map(response -> sanitize(response.text()))
                    .filter(line -> !line.isBlank())
                    .orElseGet(() -> fallback(ball));

            if (ballRepository.setAiCommentaryIfAbsent(ball.getId(), text) == 1) {
                broadcast(ball, text);
            }
        } catch (Exception ex) {
            log.error("Commentary generation failed for ball {} of match {}", ball.getSeq(), ball.getMatchId(), ex);
        } finally {
            inFlight.remove(ball.getId());
        }
    }

    private String buildPrompt(Ball b) {
        return "Delivery data: over=" + b.getOverNumber() + "." + b.getBallNumber()
                + "; bowler=" + b.getBowler()
                + "; batsman=" + b.getBatsman()
                + "; runsOffBat=" + b.getRuns()
                + "; extraRuns=" + b.getExtras()
                + "; extraType=" + (b.getExtraType() == null ? "none" : b.getExtraType())
                + "; wicket=" + b.getWicket()
                + "; wicketType=" + (b.getWicketType() == null ? "none" : b.getWicketType())
                + "; legalDelivery=" + b.getLegalDelivery();
    }

    private String sanitize(String raw) {
        String line = raw.strip().lines().findFirst().orElse("").strip();
        line = line.replaceAll("[*_`#>\"]", "").strip();
        return line.length() > 220 ? line.substring(0, 220).strip() : line;
    }

    /** Deterministic commentary built only from the ball record. */
    private String fallback(Ball b) {
        String who = b.getBowler() + " to " + b.getBatsman() + ": ";
        if (Boolean.TRUE.equals(b.getWicket())) {
            String how = b.getWicketType() == null ? "out"
                    : b.getWicketType().toLowerCase(Locale.ROOT).replace('_', ' ');
            return who + "OUT, " + how + "!";
        }
        if (b.getExtraType() != null) {
            return switch (b.getExtraType()) {
                case "WIDE" -> who + "wide, " + b.getExtras() + " extra.";
                case "NO_BALL" -> who + "no-ball" + (b.getRuns() > 0 ? ", " + b.getRuns() + " off the bat." : ".");
                case "BYE" -> who + b.getExtras() + (b.getExtras() == 1 ? " bye." : " byes.");
                case "LEG_BYE" -> who + b.getExtras() + (b.getExtras() == 1 ? " leg bye." : " leg byes.");
                default -> who + "extras.";
            };
        }
        return switch (b.getRuns()) {
            case 0 -> who + "dot ball.";
            case 1 -> who + "a single.";
            case 4 -> who + "FOUR runs!";
            case 6 -> who + "SIX runs!";
            default -> who + b.getRuns() + " runs.";
        };
    }

    private void broadcast(Ball ball, String text) {
        TextMessage message;
        try {
            message = new TextMessage(objectMapper.writeValueAsString(Map.of(
                    "type", "commentary",
                    "seq", ball.getSeq(),
                    "innings", ball.getInnings(),
                    "over", ball.getOverNumber(),
                    "ball", ball.getBallNumber(),
                    "aiCommentary", text)));
        } catch (JsonProcessingException ex) {
            log.error("Could not serialise commentary for ball {}", ball.getSeq(), ex);
            return;
        }

        for (ClientSession client : sessionManager.sessionsOf(ball.getMatchId())) {
            try {
                if (!client.enqueue(message)) {
                    sessionManager.remove(client.id());
                    client.shutdown(CloseStatus.SESSION_NOT_RELIABLE);
                }
            } catch (Exception ex) {
                sessionManager.remove(client.id());
                client.shutdown(CloseStatus.SESSION_NOT_RELIABLE);
            }
        }
    }
}