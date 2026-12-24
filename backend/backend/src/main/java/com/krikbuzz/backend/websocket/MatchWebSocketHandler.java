package com.krikbuzz.backend.websocket;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.krikbuzz.backend.ball.Ball;
import com.krikbuzz.backend.ball.BallDto;
import com.krikbuzz.backend.ball.BallRecordedEvent;
import com.krikbuzz.backend.ball.BallService;
import com.krikbuzz.backend.exception.ResourceNotFoundException;
import com.krikbuzz.backend.service.MatchService;
import com.krikbuzz.backend.websocket.WebSocketSessionManager.ClientSession;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;
import org.springframework.web.socket.handler.TextWebSocketHandler;
import org.springframework.web.util.UriComponentsBuilder;

import java.io.IOException;
import java.util.List;
import java.util.concurrent.locks.ReentrantLock;

@Component
public class MatchWebSocketHandler extends TextWebSocketHandler {

    private static final Logger log = LoggerFactory.getLogger(MatchWebSocketHandler.class);
    private static final int REPLAY_PAGE_SIZE = 500;

    private final WebSocketSessionManager sessionManager;
    private final BallService ballService;
    private final MatchService matchService;
    private final ObjectMapper objectMapper;

    public MatchWebSocketHandler(WebSocketSessionManager sessionManager,
                                 BallService ballService,
                                 MatchService matchService,
                                 ObjectMapper objectMapper) {
        this.sessionManager = sessionManager;
        this.ballService = ballService;
        this.matchService = matchService;
        this.objectMapper = objectMapper;
    }

    // ---------- connection lifecycle ----------

    @Override
    public void afterConnectionEstablished(WebSocketSession session) throws Exception {
        var params = UriComponentsBuilder.fromUri(session.getUri()).build().getQueryParams();
        String matchId = params.getFirst("matchId");
        String sinceParam = params.getFirst("since");

        if (matchId == null || matchId.isBlank()) {
            session.close(CloseStatus.BAD_DATA.withReason("matchId is required"));
            return;
        }

        long since;
        try {
            since = sinceParam == null || sinceParam.isBlank() ? 0L : Math.max(0L, Long.parseLong(sinceParam));
        } catch (NumberFormatException ex) {
            session.close(CloseStatus.BAD_DATA.withReason("since must be a number"));
            return;
        }

        try {
            matchService.getMatchById(matchId);
        } catch (ResourceNotFoundException ex) {
            session.close(CloseStatus.BAD_DATA.withReason("Unknown match"));
            return;
        }

        ClientSession client = sessionManager.create(matchId, session);
        try {
            replayAndSubscribe(client, since);
        } catch (Exception ex) {
            log.warn("Replay failed for session {}: {}", session.getId(), ex.getMessage());
            sessionManager.remove(session.getId());
            client.shutdown(CloseStatus.SERVER_ERROR);
        }
    }

    @Override
    protected void handleTextMessage(WebSocketSession session, TextMessage message) {
        // Server-push only; client messages are ignored.
    }

    @Override
    public void handleTransportError(WebSocketSession session, Throwable exception) {
        log.debug("Transport error on session {}: {}", session.getId(), exception.getMessage());
        ClientSession client = sessionManager.remove(session.getId());
        if (client != null) {
            client.shutdown(CloseStatus.SERVER_ERROR);
        }
    }

    @Override
    public void afterConnectionClosed(WebSocketSession session, CloseStatus status) {
        ClientSession client = sessionManager.remove(session.getId());
        if (client != null) {
            client.shutdown(status);
        }
    }

    // ---------- replay ----------

    private void replayAndSubscribe(ClientSession client, long since) throws IOException {
        String matchId = client.matchId();

        client.setLastSeq(Math.min(since, ballService.getLastSeq(matchId)));

        while (true) {
            List<Ball> page = ballService.getBallsAfter(matchId, client.lastSeq(), REPLAY_PAGE_SIZE);
            if (page.size() < REPLAY_PAGE_SIZE) {
                break;
            }
            for (Ball ball : page) {
                client.sendNow(toMessage(ball));
                client.setLastSeq(ball.getSeq());
            }
        }

        ReentrantLock lock = sessionManager.lockFor(matchId);
        lock.lock();
        try {
            for (Ball ball : ballService.getBallsAfter(matchId, client.lastSeq())) {
                enqueueOrFail(client, ball);
            }
            sessionManager.register(client);
        } finally {
            lock.unlock();
        }
    }

    // ---------- live broadcast ----------

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT, fallbackExecution = true)
    public void onBallRecorded(BallRecordedEvent event) {
        broadcast(event.ball());
    }

    private void broadcast(Ball ball) {
        String matchId = ball.getMatchId();
        TextMessage live;
        try {
            live = toMessage(ball);
        } catch (JsonProcessingException ex) {
            log.error("Could not serialise ball {} of match {}", ball.getSeq(), matchId, ex);
            return;
        }

        ReentrantLock lock = sessionManager.lockFor(matchId);
        lock.lock();
        try {
            for (ClientSession client : sessionManager.sessionsOf(matchId)) {
                try {
                    deliver(client, ball, live);
                } catch (Exception ex) {
                    log.debug("Dropping session {}: {}", client.id(), ex.getMessage());
                    sessionManager.remove(client.id());
                    client.shutdown(CloseStatus.SESSION_NOT_RELIABLE);
                }
            }
        } finally {
            lock.unlock();
        }
    }

    private void deliver(ClientSession client, Ball ball, TextMessage live) throws JsonProcessingException {
        long last = client.lastSeq();
        if (ball.getSeq() <= last) {
            return; // already delivered through replay
        }
        if (ball.getSeq() == last + 1) {
            if (!client.enqueue(live)) {
                throw new IllegalStateException("client closed or too slow");
            }
            client.setLastSeq(ball.getSeq());
            return;
        }
        // Gap (an earlier ball's broadcast has not run yet): fill from the database in order.
        for (Ball missed : ballService.getBallsAfter(ball.getMatchId(), last)) {
            enqueueOrFail(client, missed);
        }
    }

    private void enqueueOrFail(ClientSession client, Ball ball) {
        try {
            if (!client.enqueue(toMessage(ball))) {
                throw new IllegalStateException("client closed or too slow");
            }
            client.setLastSeq(ball.getSeq());
        } catch (JsonProcessingException ex) {
            throw new IllegalStateException("serialisation failed", ex);
        }
    }

    private TextMessage toMessage(Ball ball) throws JsonProcessingException {
        return new TextMessage(objectMapper.writeValueAsString(BallDto.from(ball)));
    }
}