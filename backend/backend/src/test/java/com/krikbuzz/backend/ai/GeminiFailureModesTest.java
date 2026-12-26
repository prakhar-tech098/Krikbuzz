package com.krikbuzz.backend.ai;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.krikbuzz.backend.ball.Ball;
import com.krikbuzz.backend.ball.BallRecordedEvent;
import com.krikbuzz.backend.ball.BallRepository;
import com.krikbuzz.backend.chat.KeywordModerationService;
import com.krikbuzz.backend.websocket.WebSocketSessionManager;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyDouble;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class GeminiFailureModesTest {

    private HttpServer server;
    private final AtomicInteger hits = new AtomicInteger();
    private volatile int status = 200;
    private volatile String body = "{}";

    @BeforeEach
    void startFakeGemini() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            hits.incrementAndGet();
            byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(status, bytes.length);
            try (OutputStream out = exchange.getResponseBody()) {
                out.write(bytes);
            }
        });
        server.start();
    }

    @AfterEach
    void stopFakeGemini() {
        server.stop(0);
    }

    private GeminiClient client() {
        return new GeminiClient("test-key", "test-model", "http://127.0.0.1:" + server.getAddress().getPort(), 1000, 0);
    }

    private static String textBody(String text) {
        return "{\"candidates\":[{\"content\":{\"parts\":[{\"text\":\"" + text + "\"}]}}]}";
    }

    private AiModerationService moderation() {
        return new AiModerationService(new KeywordModerationService(true, List.of("idiot")), client(), true);
    }

    // ---------------- quota, outage and malformed replies ----------------

    @Test
    void quotaExhaustionHttp429TripsTheCircuitAndStopsHammeringGemini() {
        status = 429;
        body = "{\"error\":{\"code\":429,\"status\":\"RESOURCE_EXHAUSTED\"}}";
        GeminiClient client = client();

        for (int i = 0; i < 3; i++) {
            assertThat(client.generate("s", "p", 20, 0.2)).isEmpty();
        }
        assertThat(client.generate("s", "p", 20, 0.2)).isEmpty();
        assertThat(hits.get()).as("the fourth call must not reach Gemini").isEqualTo(3);
    }

    @Test
    void serviceUnavailableHttp503IsAnEmptyResultNotAnException() {
        status = 503;
        assertThat(client().generate("s", "p", 20, 0.2)).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "<html>Bad gateway</html>",
            "{}",
            "[]",
            "null",
            "{\"candidates\":[{\"content\":{\"parts\":[]}}]}",
            "{\"candidates\":[{\"content\":{\"parts\":[{\"text\":\"   \"}]}}]}",
            "{\"candidates\":[{\"finishReason\":\"MAX_TOKENS\"}]}"})
    void invalidOrEmptyReplyBodiesAreTreatedAsAFailure(String malformed) {
        body = malformed;
        assertThat(client().generate("s", "p", 20, 0.2)).isEmpty();
    }

    // ---------------- moderation fallback policy: keyword filter always applies, unusable AI = allow ----------------

    @Test
    void whenGeminiIsOutTheKeywordFilterStillBlocksAbuseAndCleanMessagesPass() {
        status = 429;
        AiModerationService moderation = moderation();
        assertThat(moderation.check("you idiot").allowed()).isFalse();
        assertThat(moderation.check("what a six").allowed()).isTrue();
    }

    @Test
    void anUnintelligibleVerdictFallsBackToTheKeywordResult() {
        body = textBody("MAYBE");
        assertThat(moderation().check("great bowling").allowed()).isTrue();
    }

    @Test
    void aBlockVerdictIsHonoured() {
        body = textBody("BLOCK");
        assertThat(moderation().check("a subtle personal attack").allowed()).isFalse();
    }

    // ---------------- commentary output hygiene ----------------

    private String storedCommentaryFor(String geminiText) {
        GeminiClient gemini = mock(GeminiClient.class);
        BallRepository repository = mock(BallRepository.class);
        when(gemini.generate(anyString(), anyString(), anyInt(), anyDouble()))
                .thenReturn(Optional.of(new GeminiClient.Response(geminiText, false)));
        when(repository.setAiCommentaryIfAbsent(anyLong(), anyString())).thenReturn(1);
        AiCommentaryService service = new AiCommentaryService(gemini, repository, new WebSocketSessionManager(),
                new ObjectMapper(), true);
        try {
            Ball ball = Ball.builder().id(1L).matchId("demo").matchCycleId("c").seq(1L).innings(1).overNumber(0)
                    .ballNumber(1).runs(4).extras(0).wicket(false).batsman("R. Verma").bowler("A. Hughes")
                    .commentary("base").legalDelivery(true).build();
            service.onBallRecorded(new BallRecordedEvent(ball));
            org.mockito.ArgumentCaptor<String> text = org.mockito.ArgumentCaptor.forClass(String.class);
            verify(repository, timeout(3000)).setAiCommentaryIfAbsent(eq(1L), text.capture());
            return text.getValue();
        } finally {
            service.shutdown();
        }
    }

    @Test
    void markdownAndExtraLinesAreStrippedFromAiCommentary() {
        assertThat(storedCommentaryFor("```**Wow** what a shot!```\nsecond line")).isEqualTo("Wow what a shot!");
    }

    @Test
    void anOverlongAiCommentaryIsTruncated() {
        assertThat(storedCommentaryFor("a".repeat(1000)).length()).isLessThanOrEqualTo(220);
    }
}