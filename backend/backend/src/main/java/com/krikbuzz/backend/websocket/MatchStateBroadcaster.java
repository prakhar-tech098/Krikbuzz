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

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

@Component
public class MatchStateBroadcaster {

    private static final Logger log = LoggerFactory.getLogger(MatchStateBroadcaster.class);

    private static final Set<String> COMPLETION_EVENTS = Set.of("MATCH_COMPLETED", "ABANDONED", "NO_RESULT");
    private static final Set<String> NEW_MATCH_EVENTS = Set.of("NEW_MATCH", "MATCH_RESET");

    /** Existing frame: type "matchState". */
    public record Message(String type, String event, MatchStateChangedEvent.Snapshot match) {
    }

    /** Frames of type "match_completed" and "new_match". */
    public record CycleMessage(String type, String event, String matchCycleId, Long cycleNumber, String winner,
                               String result, String playerOfTheMatch, MatchStateChangedEvent.Snapshot match) {
    }

    private final WebSocketSessionManager sessionManager;
    private final ObjectMapper objectMapper;

    public MatchStateBroadcaster(WebSocketSessionManager sessionManager, ObjectMapper objectMapper) {
        this.sessionManager = sessionManager;
        this.objectMapper = objectMapper;
    }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT, fallbackExecution = true)
    public void onMatchStateChanged(MatchStateChangedEvent event) {
        List<TextMessage> frames = new ArrayList<>();
        try {
            MatchStateChangedEvent.Snapshot snapshot = event.match();
            boolean newMatch = NEW_MATCH_EVENTS.contains(event.event());
            boolean completed = COMPLETION_EVENTS.contains(event.event());

            if (newMatch) {
                frames.add(json(cycleMessage("new_match", event)));
            }
            frames.add(json(new Message("matchState", event.event(), snapshot)));
            if (completed) {
                frames.add(json(cycleMessage("match_completed", event)));
            }
        } catch (JsonProcessingException ex) {
            log.error("Could not serialise match state event {}", event.event(), ex);
            return;
        }

        for (ClientSession client : sessionManager.sessionsOf(event.matchId())) {
            try {
                boolean ok = true;
                for (TextMessage frame : frames) {
                    ok = client.enqueue(frame) && ok;
                }
                if (!ok) {
                    sessionManager.remove(client.id());
                    client.shutdown(CloseStatus.SESSION_NOT_RELIABLE);
                }
            } catch (Exception ex) {
                sessionManager.remove(client.id());
                client.shutdown(CloseStatus.SESSION_NOT_RELIABLE);
            }
        }
    }

    private CycleMessage cycleMessage(String type, MatchStateChangedEvent event) {
        MatchStateChangedEvent.Snapshot s = event.match();
        return new CycleMessage(type, event.event(), s.activeCycleId(), s.cycleNumber(), s.winner(), s.result(),
                s.playerOfTheMatch(), s);
    }

    private TextMessage json(Object payload) throws JsonProcessingException {
        return new TextMessage(objectMapper.writeValueAsString(payload));
    }
}