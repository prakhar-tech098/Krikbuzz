package com.krikbuzz.backend.ai;

import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;

class GeminiClientTest {

    private static final String OK_BODY =
            "{\"candidates\":[{\"content\":{\"parts\":[{\"text\":\"Four runs! What a shot.\"}]}}]}";

    private HttpServer server;
    private final AtomicInteger hits = new AtomicInteger();
    private volatile int status = 200;
    private volatile String body = OK_BODY;
    private volatile long delayMs = 0;

    @BeforeEach
    void startFakeGemini() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            hits.incrementAndGet();
            try {
                if (delayMs > 0) {
                    Thread.sleep(delayMs);
                }
            } catch (InterruptedException ignored) {
                Thread.currentThread().interrupt();
            }
            byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(status, bytes.length);
            try (OutputStream out = exchange.getResponseBody()) {
                out.write(bytes);
            } catch (IOException ignored) {
                // client gave up (timeout test)
            }
        });
        server.start();
    }

    @AfterEach
    void stopFakeGemini() {
        server.stop(0);
    }

    private GeminiClient client(String apiKey, int timeoutMs) {
        return new GeminiClient(apiKey, "test-model", "http://127.0.0.1:" + server.getAddress().getPort(), timeoutMs, 0);
    }

    private Optional<GeminiClient.Response> call(GeminiClient client) {
        return client.generate("system", "prompt", 50, 0.2);
    }

    @Test
    void returnsTheModelTextOnSuccess() {
        Optional<GeminiClient.Response> response = call(client("test-key", 2000));

        assertThat(response).isPresent();
        assertThat(response.get().text()).isEqualTo("Four runs! What a shot.");
        assertThat(response.get().safetyBlocked()).isFalse();
        assertThat(hits.get()).isEqualTo(1);
    }

    @Test
    void withoutAKeyNoRequestIsMadeAndTheCallerGetsAnEmptyResult() {
        GeminiClient client = client("", 2000);

        assertThat(client.isConfigured()).isFalse();
        assertThat(call(client)).isEmpty();
        assertThat(hits.get()).isZero();
    }

    @Test
    void aServerErrorOrBadResponseIsReportedAsEmptyNotAsAnException() {
        status = 500;
        assertThat(call(client("test-key", 2000))).isEmpty();

        status = 200;
        body = "{\"candidates\":[]}";
        assertThat(call(client("test-key", 2000))).isEmpty();
    }

    @Test
    void aSlowGeminiTimesOutQuicklyInsteadOfHangingTheCaller() {
        delayMs = 2000;
        long start = System.nanoTime();

        Optional<GeminiClient.Response> response = call(client("test-key", 300));

        assertThat(response).isEmpty();
        assertThat((System.nanoTime() - start) / 1_000_000).isLessThan(1500L);
    }

    @Test
    void theCircuitOpensAfterThreeConsecutiveFailuresAndStopsCallingGemini() {
        status = 500;
        GeminiClient client = client("test-key", 2000);

        call(client);
        call(client);
        call(client);
        assertThat(hits.get()).isEqualTo(3);

        status = 200;                                   // even though Gemini has recovered, the circuit is open
        assertThat(call(client)).isEmpty();
        assertThat(call(client)).isEmpty();
        assertThat(hits.get()).as("no further requests while the circuit is open").isEqualTo(3);
    }

    @Test
    void onlyConsecutiveFailuresOpenTheCircuit() {
        GeminiClient client = client("test-key", 2000);

        status = 500;
        call(client);
        call(client);
        status = 200;
        assertThat(call(client)).isPresent();           // success resets the counter
        status = 500;
        call(client);
        call(client);
        status = 200;
        assertThat(call(client)).as("still closed: only two failures in a row").isPresent();
        assertThat(hits.get()).isEqualTo(6);
    }

    @Test
    void aSafetyBlockedPromptIsReportedAndIsNotCountedAsAFailure() {
        body = "{\"promptFeedback\":{\"blockReason\":\"SAFETY\"}}";
        GeminiClient client = client("test-key", 2000);

        for (int i = 0; i < 5; i++) {
            Optional<GeminiClient.Response> response = call(client);
            assertThat(response).isPresent();
            assertThat(response.get().safetyBlocked()).isTrue();
        }
        assertThat(hits.get()).as("the circuit stays closed").isEqualTo(5);
    }
}