package com.krikbuzz.backend.chat;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.krikbuzz.backend.chat.ChatService.ChatMessageSavedEvent;
import com.krikbuzz.backend.websocket.WebSocketSessionManager;
import com.krikbuzz.backend.websocket.WebSocketSessionManager.ClientSession;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.TextMessage;

@Component
public class ChatWebSocketBroadcaster {

    private static final Logger log = LoggerFactory.getLogger(ChatWebSocketBroadcaster.class);

    private final WebSocketSessionManager sessionManager;
    private final ObjectMapper objectMapper;

    public ChatWebSocketBroadcaster(WebSocketSessionManager sessionManager, ObjectMapper objectMapper) {
        this.sessionManager = sessionManager;
        this.objectMapper = objectMapper;
    }

    /** Only messages that were accepted and committed are ever broadcast. */
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT, fallbackExecution = true)
    public void onChatMessageSaved(ChatMessageSavedEvent event) {
        TextMessage payload;
        try {
            payload = new TextMessage(objectMapper.writeValueAsString(event.message()));
        } catch (JsonProcessingException ex) {
            log.error("Could not serialise chat message {}", event.message().id(), ex);
            return;
        }

        for (ClientSession client : sessionManager.sessionsOf(event.matchId())) {
            try {
                if (!client.enqueue(payload)) {
                    sessionManager.remove(client.id());
                    client.shutdown(CloseStatus.SESSION_NOT_RELIABLE);
                }
            } catch (Exception ex) {
                log.debug("Chat broadcast failed for session {}: {}", client.id(), ex.getMessage());
                sessionManager.remove(client.id());
                client.shutdown(CloseStatus.SESSION_NOT_RELIABLE);
            }
        }
    }
}