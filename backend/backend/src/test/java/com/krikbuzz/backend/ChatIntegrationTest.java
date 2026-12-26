package com.krikbuzz.backend;

import com.fasterxml.jackson.databind.JsonNode;
import com.krikbuzz.backend.chat.ChatMessage;
import com.krikbuzz.backend.match.MatchFormat;
import com.krikbuzz.backend.support.IntegrationTestBase;
import com.krikbuzz.backend.support.MatchScript;
import com.krikbuzz.backend.support.WsTestClient;
import org.junit.jupiter.api.Test;
import org.springframework.data.domain.PageRequest;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class ChatIntegrationTest extends IntegrationTestBase {

    private Resp chat(Fan fan, String matchId, String text) throws Exception {
        return post("/api/matches/" + matchId + "/chat", fan.token(), Map.of("text", text));
    }

    private List<String> texts(String matchId) throws Exception {
        List<String> out = new java.util.ArrayList<>();
        for (JsonNode m : get("/api/matches/" + matchId + "/chat", null).body().get("messages")) {
            out.add(m.get("text").asText());
        }
        return out;
    }

    @Test
    void messagesArePersistedAndReturnedInOrder() throws Exception {
        String id = newScript().create(MatchFormat.T20);
        Fan fan = signupFan("persist");

        Resp first = chat(fan, id, "first");
        chat(fan, id, "second");
        chat(fan, id, "third");

        assertThat(first.status()).isEqualTo(201);
        assertThat(first.body().get("type").asText()).isEqualTo("chat");
        assertThat(first.body().get("username").asText()).isEqualTo(fan.name());
        assertThat(first.body().get("matchCycleId").asText()).isEqualTo(activeCycle(id));
        assertThat(texts(id)).containsExactly("first", "second", "third");

        List<ChatMessage> stored = chatRepository.findRecent(activeCycle(id), PageRequest.of(0, 10));
        assertThat(stored).hasSize(3);
    }

    @Test
    void messagesReachConnectedFansOfThatMatchOnly() throws Exception {
        String matchA = newScript().create(MatchFormat.T20);
        String matchB = newScript().create(MatchFormat.T20);
        Fan sender = signupFan("sender");

        try (WsTestClient inA = WsTestClient.connect(port, matchA, 0);
             WsTestClient anotherInA = WsTestClient.connect(port, matchA, 0);
             WsTestClient inB = WsTestClient.connect(port, matchB, 0)) {
            awaitTrue("chat clients registered", 3000,
                    () -> sessionManager.connectionCount(matchA) == 2
                            && sessionManager.connectionCount(matchB) == 1);
            chat(sender, matchA, "What a fantastic shot!");

            WsTestClient.Frame frame = inA.awaitFrame(f -> f.type().equals("chat"), 3000);
            assertThat(frame).isNotNull();
            assertThat(frame.json().get("text").asText()).isEqualTo("What a fantastic shot!");
            assertThat(frame.json().get("username").asText()).isEqualTo(sender.name());
            assertThat(frame.json().get("matchCycleId").asText()).isEqualTo(activeCycle(matchA));
            assertThat(anotherInA.awaitFrame(f -> f.type().equals("chat"), 3000)).isNotNull();

            Thread.sleep(1500);
            assertThat(inB.ofType("chat")).as("fans of another match must not receive it").isEmpty();
        }
        assertThat(texts(matchB)).isEmpty();
    }

    @Test
    void theSixthMessageInTenSecondsIsRejectedWith429() throws Exception {
        String id = newScript().create(MatchFormat.T20);
        Fan fan = signupFan("spam");

        for (int i = 1; i <= 5; i++) {
            assertThat(chat(fan, id, "message " + i).status()).as("message %d", i).isEqualTo(201);
        }
        Resp limited = chat(fan, id, "message 6");

        assertThat(limited.status()).isEqualTo(429);
        assertThat(limited.header("Retry-After")).isNotNull();
        assertThat(Integer.parseInt(limited.header("Retry-After"))).isBetween(1, 10);
        assertThat(texts(id)).hasSize(5);
        assertThat(chat(signupFan("other"), id, "someone else is not limited").status()).isEqualTo(201);
    }

    @Test
    void abusiveMessagesAreRejectedWith422AndNeverSavedOrBroadcast() throws Exception {
        String id = newScript().create(MatchFormat.T20);
        Fan fan = signupFan("abuse");

        try (WsTestClient listener = WsTestClient.connect(port, id, 0)) {
            awaitTrue("chat listener registered", 3000, () -> sessionManager.connectionCount(id) == 1);
            Resp r = chat(fan, id, "you are an idiot");
            assertThat(r.status()).isEqualTo(422);

            Thread.sleep(1200);
            assertThat(listener.ofType("chat")).isEmpty();
        }
        assertThat(texts(id)).isEmpty();
        assertThat(chatRepository.findRecent(activeCycle(id), PageRequest.of(0, 10))).isEmpty();
    }

    @Test
    void emptyAndOversizedMessagesAreRejectedWith400() throws Exception {
        String id = newScript().create(MatchFormat.T20);
        Fan fan = signupFan("invalid");

        assertThat(chat(fan, id, "   ").status()).isEqualTo(400);
        assertThat(chat(fan, id, "x".repeat(501)).status()).isEqualTo(400);
        assertThat(chat(fan, id, "x".repeat(500)).status()).isEqualTo(201);
    }

    @Test
    void anOldMatchChatNeverAppearsInTheNextMatchCycleButStaysInTheDatabase() throws Exception {
        MatchScript m = newScript();
        String id = m.create(MatchFormat.T20);
        Fan fan = signupFan("cycle");
        chat(fan, id, "chat of match one");
        String oldCycle = activeCycle(id);
        assertThat(texts(id)).containsExactly("chat of match one");

        lifecycle.abandonMatch(id, false);
        lifecycle.startNewCycle(id, MatchFormat.T20);

        assertThat(texts(id)).as("the new match starts with an empty chat").isEmpty();
        assertThat(chatRepository.findRecent(oldCycle, PageRequest.of(0, 10)))
                .as("the old messages are preserved as history").hasSize(1);

        Resp fresh = chat(fan, id, "chat of match two");
        assertThat(fresh.body().get("matchCycleId").asText()).isEqualTo(activeCycle(id)).isNotEqualTo(oldCycle);
        assertThat(texts(id)).containsExactly("chat of match two");
    }

    @Test
    void onlyFansCanSendChat() throws Exception {
        String id = newScript().create(MatchFormat.T20);
        assertThat(post("/api/matches/" + id + "/chat", null, Map.of("text", "hi")).status()).isEqualTo(401);
        assertThat(post("/api/matches/" + id + "/chat", adminToken(), Map.of("text", "hi")).status()).isEqualTo(403);
    }
}