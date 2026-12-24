package com.krikbuzz.backend.websocket;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.krikbuzz.backend.match.MatchStateChangedEvent;
import com.krikbuzz.backend.websocket.WebSocketSessionManager.ClientSession;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.TextMessage;

@Component
public class MatchStateBroadcaster {

    private static final Logger log = LoggerFactory.getLogger(MatchStateBroadcaster.class);

    public record Message(String type, String event, MatchStateChangedEvent.Snapshot match) {
    }

    private final WebSocketSessionManager sessionManager;
    private final ObjectMapper objectMapper;

    public MatchStateBroadcaster(WebSocketSessionManager sessionManager, ObjectMapper objectMapper) {
        this.sessionManager = sessionManager;
        this.objectMapper = objectMapper;
    }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT, fallbackExecution = true)
    public void onMatchStateChanged(MatchStateChangedEvent event) {
        TextMessage payload;
        try {
            payload = new TextMessage(objectMapper.writeValueAsString(
                    new Message("matchState", event.event(), event.match())));
        } catch (JsonProcessingException ex) {
            log.error("Could not serialise match state event {}", event.event(), ex);
            return;
        }

        for (ClientSession client : sessionManager.sessionsOf(event.matchId())) {
            try {
                if (!client.enqueue(payload)) {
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