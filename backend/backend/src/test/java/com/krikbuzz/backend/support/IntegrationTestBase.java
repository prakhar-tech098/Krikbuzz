package com.krikbuzz.backend.support;

import com.krikbuzz.backend.websocket.WebSocketSessionManager;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.krikbuzz.backend.ball.BallRepository;
import com.krikbuzz.backend.ball.BallService;
import com.krikbuzz.backend.chat.ChatRepository;
import com.krikbuzz.backend.entity.Match;
import com.krikbuzz.backend.match.MatchCycleRepository;
import com.krikbuzz.backend.match.MatchFormat;
import com.krikbuzz.backend.match.MatchLifecycleService;
import com.krikbuzz.backend.repository.MatchRepository;
import com.krikbuzz.backend.service.MatchService;
import com.krikbuzz.backend.simulator.BallGenerator;
import com.krikbuzz.backend.simulator.TeamRosters;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.ApplicationContextInitializer;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.ContextConfiguration;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpHeaders;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * One shared Spring context (real PostgreSQL test database, real HTTP server on a random port, real simulator
 * restricted to the 'simtest' match). Every test creates its own match with {@link MatchScript}, so tests never
 * touch the demo match or each other.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("test")
@ContextConfiguration(initializers = IntegrationTestBase.SafetyInitializer.class)
@Import(IntegrationTestBase.SeedConfig.class)
@ExtendWith(DatabaseAvailableCondition.class)
public abstract class IntegrationTestBase {

    public static final String SIM_MATCH_ID = "simtest";
    public static final String ADMIN_EMAIL = "admin@test.local";
    public static final String ADMIN_PASSWORD = "AdminPass123!";

    /** Refuses to start the context against a database whose URL does not look like a test database. */
    public static class SafetyInitializer implements ApplicationContextInitializer<ConfigurableApplicationContext> {
        @Override
        public void initialize(ConfigurableApplicationContext context) {
            String url = context.getEnvironment().getProperty("spring.datasource.url", "");
            if (!url.toLowerCase().contains("test")) {
                throw new IllegalStateException("Refusing to run create-drop integration tests against '" + url
                        + "'. Use a database whose name contains 'test' (TEST_DB_URL).");
            }
        }
    }

    @TestConfiguration
    public static class SeedConfig {
        @Bean
        ApplicationRunner seedSimulatorMatch(MatchRepository repository) {
            return args -> {
                if (!repository.existsById(SIM_MATCH_ID)) {
                    Match match = Match.builder().id(SIM_MATCH_ID).teamA("India").teamB("Australia")
                            .status("UPCOMING").build();
                    match.resetToUpcoming(MatchFormat.T20);
                    repository.save(match);
                }
            };
        }
    }

    @Value("${local.server.port}")
    protected int port;

    @Value("${jwt.secret}")
    protected String jwtSecret;

    @Autowired protected MatchRepository matchRepository;
    @Autowired protected MatchCycleRepository cycleRepository;
    @Autowired protected MatchLifecycleService lifecycle;
    @Autowired protected MatchService matchService;
    @Autowired protected BallService ballService;
    @Autowired protected BallRepository ballRepository;
    @Autowired protected ChatRepository chatRepository;
    @Autowired protected BallGenerator generator;
    @Autowired protected TeamRosters rosters;
    @Autowired protected WebSocketSessionManager sessionManager;

    protected final ObjectMapper json = new ObjectMapper();
    protected final HttpClient http = HttpClient.newHttpClient();

    // ---------------------------------------------------------------- HTTP

    public record Resp(int status, JsonNode body, String raw, HttpHeaders headers) {
        public String header(String name) {
            return headers.firstValue(name).orElse(null);
        }
    }

    public record Fan(String token, long id, String name, String email) {
    }

    @FunctionalInterface
    public interface Check {
        boolean ok() throws Exception;
    }

    protected Resp request(String method, String path, String token, Object body) throws Exception {
        HttpRequest.Builder builder = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path))
                .timeout(Duration.ofSeconds(20));
        if (token != null) {
            builder.header("Authorization", "Bearer " + token);
        }
        HttpRequest.BodyPublisher publisher = HttpRequest.BodyPublishers.noBody();
        if (body != null) {
            builder.header("Content-Type", "application/json");
            publisher = HttpRequest.BodyPublishers.ofString(
                    body instanceof String s ? s : json.writeValueAsString(body));
        }
        HttpResponse<String> response = http.send(builder.method(method, publisher).build(),
                HttpResponse.BodyHandlers.ofString());
        JsonNode node;
        try {
            node = response.body() == null || response.body().isBlank()
                    ? json.nullNode() : json.readTree(response.body());
        } catch (Exception ex) {
            node = json.nullNode();
        }
        return new Resp(response.statusCode(), node, response.body(), response.headers());
    }

    protected Resp get(String path, String token) throws Exception {
        return request("GET", path, token, null);
    }

    protected Resp post(String path, String token, Object body) throws Exception {
        return request("POST", path, token, body);
    }

    protected Fan signupFan(String label) throws Exception {
        String suffix = UUID.randomUUID().toString().substring(0, 8);
        String name = label + "-" + suffix;
        String email = label + "-" + UUID.randomUUID() + "@example.com";
        Resp r = post("/api/auth/signup", null, Map.of("name", name, "email", email, "password", "password123"));
        assertThat(r.status()).as("signup: %s", r.raw()).isEqualTo(201);
        return new Fan(r.body().get("token").asText(), r.body().get("user").get("id").asLong(), name, email);
    }

    protected String adminToken() throws Exception {
        Resp r = post("/api/auth/login", null, Map.of("email", ADMIN_EMAIL, "password", ADMIN_PASSWORD));
        assertThat(r.status()).as("admin login: %s", r.raw()).isEqualTo(200);
        return r.body().get("token").asText();
    }

    // ---------------------------------------------------------------- helpers

    protected MatchScript newScript() {
        return new MatchScript(matchRepository, lifecycle, ballService, generator, rosters);
    }

    protected JsonNode matchJson(String matchId) throws Exception {
        return get("/api/matches/" + matchId, null).body();
    }

    protected String status(String matchId) throws Exception {
        return matchJson(matchId).path("status").asText();
    }

    protected String activeCycle(String matchId) throws Exception {
        return matchJson(matchId).path("activeCycleId").asText();
    }

    protected long lastSeq(String matchId) throws Exception {
        JsonNode balls = get("/api/matches/" + matchId + "/balls?last=1", null).body().path("balls");
        return balls.isEmpty() ? 0 : balls.get(balls.size() - 1).get("seq").asLong();
    }

    protected void awaitTrue(String what, long timeoutMs, Check check) throws Exception {
        long deadline = System.currentTimeMillis() + timeoutMs;
        while (System.currentTimeMillis() < deadline) {
            if (check.ok()) {
                return;
            }
            Thread.sleep(100);
        }
        throw new AssertionError("Timed out after " + timeoutMs + " ms waiting for: " + what);
    }
}