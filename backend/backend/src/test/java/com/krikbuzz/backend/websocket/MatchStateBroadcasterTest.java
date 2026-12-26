package com.krikbuzz.backend.websocket;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.krikbuzz.backend.match.MatchStateChangedEvent;
import com.krikbuzz.backend.match.MatchStateChangedEvent.Snapshot;
import com.krikbuzz.backend.websocket.WebSocketSessionManager.ClientSession;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;

import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class MatchStateBroadcasterTest {

    private final ObjectMapper mapper = new ObjectMapper();
    private final WebSocketSessionManager sessionManager = new WebSocketSessionManager();
    private final MatchStateBroadcaster broadcaster = new MatchStateBroadcaster(sessionManager, mapper);

    private Snapshot snapshot(String cycleId, long number, String status, String winner, String result) {
        return new Snapshot("demo", "India", "Australia", status, "T20", 2, 2, 20, null, winner, result, null,
                "India", "BAT", cycleId, number);
    }

    private WebSocketSession connectedFan() {
        WebSocketSession session = mock(WebSocketSession.class);
        when(session.getId()).thenReturn("fan-1");
        when(session.isOpen()).thenReturn(true);
        ClientSession client = sessionManager.create("demo", session);
        sessionManager.register(client);
        return session;
    }

    private List<JsonNode> framesSentTo(WebSocketSession session, int expected) throws Exception {
        ArgumentCaptor<TextMessage> captor = ArgumentCaptor.forClass(TextMessage.class);
        verify(session, timeout(3000).times(expected)).sendMessage(captor.capture());
        List<JsonNode> frames = new ArrayList<>();
        for (TextMessage message : captor.getAllValues()) {
            frames.add(mapper.readTree(message.getPayload()));
        }
        return frames;
    }

    @Test
    void completionIsBroadcastWithTheResultAndTheCycleId() throws Exception {
        WebSocketSession fan = connectedFan();

        broadcaster.onMatchStateChanged(new MatchStateChangedEvent("demo", "MATCH_COMPLETED",
                snapshot("cycle-1", 1, "COMPLETED", "India", "India won by 13 runs")));

        List<JsonNode> frames = framesSentTo(fan, 2);
        assertThat(frames).extracting(f -> f.get("type").asText()).containsExactly("matchState", "match_completed");

        JsonNode completed = frames.get(1);
        assertThat(completed.get("matchCycleId").asText()).isEqualTo("cycle-1");
        assertThat(completed.get("winner").asText()).isEqualTo("India");
        assertThat(completed.get("result").asText()).isEqualTo("India won by 13 runs");
    }

    @Test
    void theNextMatchIsAnnouncedAsNewMatchWithItsOwnCycleId() throws Exception {
        WebSocketSession fan = connectedFan();

        broadcaster.onMatchStateChanged(new MatchStateChangedEvent("demo", "NEW_MATCH",
                snapshot("cycle-2", 2, "UPCOMING", null, null)));

        List<JsonNode> frames = framesSentTo(fan, 2);
        assertThat(frames).extracting(f -> f.get("type").asText()).containsExactly("new_match", "matchState");
        assertThat(frames.get(0).get("matchCycleId").asText()).isEqualTo("cycle-2");
        assertThat(frames.get(0).get("cycleNumber").asLong()).isEqualTo(2L);
        assertThat(frames.get(1).get("match").get("activeCycleId").asText()).isEqualTo("cycle-2");
    }

    @Test
    void aCompletionIsFollowedByTheNewMatchInOrderAndWithDifferentCycleIds() throws Exception {
        WebSocketSession fan = connectedFan();

        broadcaster.onMatchStateChanged(new MatchStateChangedEvent("demo", "MATCH_COMPLETED",
                snapshot("cycle-1", 1, "COMPLETED", "India", "India won by 13 runs")));
        broadcaster.onMatchStateChanged(new MatchStateChangedEvent("demo", "NEW_MATCH",
                snapshot("cycle-2", 2, "UPCOMING", null, null)));

        List<JsonNode> frames = framesSentTo(fan, 4);
        assertThat(frames).extracting(f -> f.get("type").asText())
                .containsExactly("matchState", "match_completed", "new_match", "matchState");
        assertThat(frames.get(1).get("matchCycleId").asText()).isEqualTo("cycle-1");
        assertThat(frames.get(2).get("matchCycleId").asText()).isEqualTo("cycle-2");
    }

    @Test
    void anAdminResetIsAlsoAnnouncedAsANewMatch() throws Exception {
        WebSocketSession fan = connectedFan();

        broadcaster.onMatchStateChanged(new MatchStateChangedEvent("demo", "MATCH_RESET",
                snapshot("cycle-3", 3, "UPCOMING", null, null)));

        List<JsonNode> frames = framesSentTo(fan, 2);
        assertThat(frames.get(0).get("type").asText()).isEqualTo("new_match");
        assertThat(frames.get(1).get("event").asText()).isEqualTo("MATCH_RESET");
    }
}