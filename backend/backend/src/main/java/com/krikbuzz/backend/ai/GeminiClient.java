package com.krikbuzz.backend.ai;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Thin Gemini REST client. The API key is sent in a header (never in the URL or logs) and never leaves
 * the backend. Every failure mode returns Optional.empty() so callers can fall back; a small circuit
 * breaker stops hammering Gemini after repeated failures.
 */
@Component
public class GeminiClient {

    private static final Logger log = LoggerFactory.getLogger(GeminiClient.class);
    private static final int FAILURE_THRESHOLD = 3;
    private static final long CIRCUIT_OPEN_MS = 30_000;

    /** text may be empty when the prompt itself was blocked by Gemini's safety filters. */
    public record Response(String text, boolean safetyBlocked) {
    }

    private final RestClient restClient;
    private final ObjectMapper objectMapper = new ObjectMapper();
    private final String apiKey;
    private final String model;
    private final int thinkingBudget;

    private final AtomicInteger consecutiveFailures = new AtomicInteger();
    private volatile long circuitOpenUntil;

    public GeminiClient(@Value("${gemini.api-key:}") String apiKey,
                        @Value("${gemini.model:gemini-3.5-flash-lite}") String model,
                        @Value("${gemini.base-url:https://generativelanguage.googleapis.com/v1beta}") String baseUrl,
                        @Value("${gemini.timeout-ms:4000}") int timeoutMs,
                        @Value("${gemini.thinking-budget:0}") int thinkingBudget) {
        this.apiKey = apiKey == null ? "" : apiKey.trim();
        this.model = model == null ? "gemini-3.5-flash-lite" : model.trim();
        this.thinkingBudget = thinkingBudget;

        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(timeoutMs);
        factory.setReadTimeout(timeoutMs);
        this.restClient = RestClient.builder().baseUrl(baseUrl).requestFactory(factory).build();

        log.info("GeminiClient configured with baseUrl='{}', model='{}'", baseUrl, this.model);

        if (this.apiKey.isEmpty()) {
            log.warn("GEMINI_API_KEY is not set: AI features will use deterministic fallbacks");
        }
    }

    public boolean isConfigured() {
        return !apiKey.isEmpty();
    }

    public Optional<Response> generate(String systemInstruction, String prompt, int maxOutputTokens, double temperature) {
        if (!isConfigured() || System.currentTimeMillis() < circuitOpenUntil) {
            return Optional.empty();
        }

        try {
            Map<String, Object> generationConfig = new HashMap<>();
            generationConfig.put("temperature", temperature);
            generationConfig.put("maxOutputTokens", maxOutputTokens);
            if (thinkingBudget >= 0) {
                generationConfig.put("thinkingConfig", Map.of("thinkingBudget", thinkingBudget));
            }

            Map<String, Object> body = Map.of(
                    "systemInstruction", Map.of("parts", List.of(Map.of("text", systemInstruction))),
                    "contents", List.of(Map.of("role", "user", "parts", List.of(Map.of("text", prompt)))),
                    "generationConfig", generationConfig);

            byte[] raw = restClient.post()
                    .uri("/models/{model}:generateContent", model)
                    .header("x-goog-api-key", apiKey)
                    .accept(MediaType.APPLICATION_JSON)
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(body)
                    .exchange((req, res) -> {
                        if (res.getStatusCode().isError()) {
                            String errBody = new String(res.getBody().readAllBytes(), java.nio.charset.StandardCharsets.UTF_8);
                            throw new RuntimeException(res.getStatusCode() + ": " + errBody);
                        }
                        return res.getBody().readAllBytes();
                    });

            JsonNode json = (raw == null || raw.length == 0) ? null : objectMapper.readTree(raw);

            if (json != null && json.path("promptFeedback").hasNonNull("blockReason")) {
                consecutiveFailures.set(0);
                return Optional.of(new Response("", true));
            }

            String text = extractText(json);
            if (text.isBlank()) {
                recordFailure("empty response");
                return Optional.empty();
            }

            consecutiveFailures.set(0);
            return Optional.of(new Response(text.trim(), false));
        } catch (Exception ex) {
            recordFailure(ex.getClass().getSimpleName() + ": " + ex.getMessage());
            return Optional.empty();
        }
    }

    private String extractText(JsonNode json) {
        if (json == null) {
            return "";
        }
        StringBuilder sb = new StringBuilder();
        for (JsonNode part : json.path("candidates").path(0).path("content").path("parts")) {
            sb.append(part.path("text").asText(""));
        }
        return sb.toString();
    }

    private void recordFailure(String reason) {
        int failures = consecutiveFailures.incrementAndGet();
        log.warn("Gemini call failed ({}): {}", failures, reason);
        if (failures >= FAILURE_THRESHOLD) {
            circuitOpenUntil = System.currentTimeMillis() + CIRCUIT_OPEN_MS;
            consecutiveFailures.set(0);
            log.warn("Gemini circuit opened for {} ms; using fallbacks", CIRCUIT_OPEN_MS);
        }
    }
}
