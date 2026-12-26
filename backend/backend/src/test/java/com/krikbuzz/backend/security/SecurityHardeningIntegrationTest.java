package com.krikbuzz.backend.security;

import com.fasterxml.jackson.databind.JsonNode;
import com.krikbuzz.backend.match.MatchFormat;
import com.krikbuzz.backend.support.IntegrationTestBase;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

import java.net.URI;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class SecurityHardeningIntegrationTest extends IntegrationTestBase {

    private static final String ALLOWED_ORIGIN = "http://localhost:5173";
    private static final String BCRYPT = "^\\$2[aby]\\$\\d{2}\\$[./A-Za-z0-9]{53}$";

    @Autowired JdbcTemplate jdbc;

    private Resp raw(String method, String path, String token, String contentType, String body) throws Exception {
        HttpRequest.Builder builder = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path))
                .timeout(Duration.ofSeconds(20));
        if (token != null) builder.header("Authorization", "Bearer " + token);
        if (contentType != null) builder.header("Content-Type", contentType);
        HttpRequest.BodyPublisher publisher = body == null
                ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofString(body);
        return toResp(http.send(builder.method(method, publisher).build(), HttpResponse.BodyHandlers.ofString()));
    }

    private Resp cors(String method, String path, String origin, String requestMethod) throws Exception {
        HttpRequest.Builder builder = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path))
                .timeout(Duration.ofSeconds(20)).header("Origin", origin);
        if (requestMethod != null) {
            builder.header("Access-Control-Request-Method", requestMethod)
                    .header("Access-Control-Request-Headers", "authorization,content-type");
        }
        return toResp(http.send(builder.method(method, HttpRequest.BodyPublishers.noBody()).build(),
                HttpResponse.BodyHandlers.ofString()));
    }

    private Resp toResp(HttpResponse<String> r) {
        JsonNode node;
        try {
            node = r.body() == null || r.body().isBlank() ? json.nullNode() : json.readTree(r.body());
        } catch (Exception ex) {
            node = json.nullNode();
        }
        return new Resp(r.statusCode(), node, r.body(), r.headers());
    }

    // ---------------- credentials ----------------

    @Test
    void passwordsAreStoredAsBcryptHashesNeverAsPlaintext() throws Exception {
        Fan fan = signupFan("hash");
        String stored = jdbc.queryForObject("select password from users where email = ?", String.class, fan.email());
        assertThat(stored).matches(BCRYPT).isNotEqualTo("password123");

        String admin = jdbc.queryForObject("select password from users where email = ?", String.class, ADMIN_EMAIL);
        assertThat(admin).matches(BCRYPT).isNotEqualTo(ADMIN_PASSWORD);
    }

    // ---------------- private data ----------------

    @Test
    void aFansPredictionsAreNeverVisibleToAnotherFan() throws Exception {
        String id = newScript().create(MatchFormat.T20);
        lifecycle.startMatch(id, "India", "BAT");
        Fan alice = signupFan("alice");
        Fan bob = signupFan("bob");
        assertThat(post("/api/matches/" + id + "/predictions", alice.token(),
                Map.of("innings", 1, "over", 3, "bucket", "6-10")).status()).isEqualTo(201);

        assertThat(get("/api/matches/" + id + "/predictions/my", alice.token()).body().get("predictions")).hasSize(1);
        assertThat(get("/api/matches/" + id + "/predictions/my", bob.token()).body().get("predictions")).isEmpty();
        assertThat(get("/api/matches/" + id + "/predictions/my", adminToken()).status()).isEqualTo(403);
    }

    // ---------------- malformed and hostile input ----------------

    @Test
    void malformedBodiesAreClientErrors() throws Exception {
        assertThat(raw("POST", "/api/auth/login", null, "application/json", "{ not json").status()).isEqualTo(400);
        assertThat(raw("POST", "/api/auth/login", null, "application/json", "").status()).isEqualTo(400);
        assertThat(raw("POST", "/api/auth/login", null, "application/json", "[]").status()).isEqualTo(400);
        assertThat(raw("POST", "/api/auth/signup", null, "application/json", "{}").status()).isEqualTo(400);
        Fan fan = signupFan("malformed");
        String id = newScript().create(MatchFormat.T20);
        assertThat(raw("POST", "/api/matches/" + id + "/predictions", fan.token(), "application/json",
                "{\"innings\":\"abc\",\"over\":1,\"bucket\":\"0-5\"}").status()).isEqualTo(400);
    }

    @Test
    void anUnsupportedContentTypeIsA415NotA500() throws Exception {
        Resp r = raw("POST", "/api/auth/login", null, "text/plain", "email=a&password=b");
        assertThat(r.status()).as("needs Fix 2").isEqualTo(415);
    }

    @Test
    void badQueryParametersAreA400NotA500() throws Exception {
        String id = newScript().create(MatchFormat.T20);
        String admin = adminToken();

        assertThat(get("/api/matches/" + id + "/cycles?limit=abc", null).status()).as("cycles limit").isEqualTo(400);
        assertThat(get("/api/matches/" + id + "/chat?limit=abc", null).status()).as("chat limit").isEqualTo(400);
        assertThat(get("/api/matches/" + id + "/scorecard?innings=abc", null).status()).as("scorecard").isEqualTo(400);
        assertThat(post("/api/admin/simulator/speed?mode=WARP", admin, null).status()).as("speed").isEqualTo(400);
        assertThat(post("/api/admin/matches/" + id + "/reset?format=CHESS", admin, null).status()).as("format").isEqualTo(400);
    }

    @Test
    void hugePayloadsAreRejectedCleanlyAndQuickly() throws Exception {
        long start = System.nanoTime();
        Resp signup = raw("POST", "/api/auth/signup", null, "application/json",
                "{\"name\":\"" + "x".repeat(2_000_000) + "\",\"email\":\"big@example.com\",\"password\":\"password123\"}");
        assertThat(signup.status()).isEqualTo(400);

        Fan fan = signupFan("huge");
        String id = newScript().create(MatchFormat.T20);
        assertThat(post("/api/matches/" + id + "/chat", fan.token(), Map.of("text", "x".repeat(600_000))).status())
                .isEqualTo(400);
        assertThat(Duration.ofNanos(System.nanoTime() - start)).isLessThan(Duration.ofSeconds(20));
    }

    @Test
    void injectionStyleInputIsHarmless() throws Exception {
        Resp login = post("/api/auth/login", null, Map.of("email", "' OR 1=1 --", "password", "x"));
        assertThat(login.status()).isIn(400, 401);
        Resp signup = post("/api/auth/signup", null,
                Map.of("name", "Robert'); DROP TABLE users;--", "email", "bobby-" + System.nanoTime() + "@example.com",
                        "password", "password123"));
        assertThat(signup.status()).isEqualTo(201);
        assertThat(jdbc.queryForObject("select count(*) from users", Integer.class)).isPositive();
    }

    @Test
    void unknownRoutesAndWrongMethodsAreNeverServerErrors() throws Exception {
        Fan fan = signupFan("routes");
        assertThat(get("/api/does-not-exist", fan.token()).status()).isEqualTo(404);
        assertThat(request("DELETE", "/api/matches", fan.token(), null).status()).isEqualTo(405);
    }

    @Test
    void errorBodiesNeverLeakInternals() throws Exception {
        Fan fan = signupFan("leak");
        String id = newScript().create(MatchFormat.T20);
        List<String> bodies = new ArrayList<>();
        bodies.add(post("/api/auth/login", null, Map.of("email", "nobody@example.com", "password", "wrong")).raw());
        bodies.add(raw("POST", "/api/auth/login", null, "application/json", "{ nope").raw());
        bodies.add(get("/api/matches/missing/scorecard", null).raw());
        bodies.add(get("/api/matches/" + id + "/predictions/my", null).raw());
        bodies.add(post("/api/matches/" + id + "/predictions", fan.token(),
                Map.of("innings", 1, "over", 99, "bucket", "0-5")).raw());

        for (String body : bodies) {
            assertThat(body).doesNotContain("at com.krikbuzz").doesNotContain("java.lang.")
                    .doesNotContain("org.springframework").doesNotContain("org.hibernate").doesNotContain("SQLState");
        }
    }

    // ---------------- CORS ----------------

    @Test
    void corsAllowsOnlyTheConfiguredOrigins() throws Exception {
        Resp allowed = cors("OPTIONS", "/api/auth/login", ALLOWED_ORIGIN, "POST");
        assertThat(allowed.status()).isEqualTo(200);
        assertThat(allowed.header("Access-Control-Allow-Origin")).isEqualTo(ALLOWED_ORIGIN);
        assertThat(allowed.header("Access-Control-Allow-Credentials")).isNull();
        assertThat(allowed.header("Access-Control-Allow-Methods")).contains("POST");

        Resp evil = cors("OPTIONS", "/api/auth/login", "https://evil.example", "POST");
        assertThat(evil.status()).isEqualTo(403);
        assertThat(evil.header("Access-Control-Allow-Origin")).isNull();

        Resp simple = cors("GET", "/api/health", "https://evil.example", null);
        assertThat(simple.header("Access-Control-Allow-Origin")).isNull();
    }
}