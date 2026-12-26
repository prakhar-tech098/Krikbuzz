package com.krikbuzz.backend;

import com.fasterxml.jackson.databind.JsonNode;
import com.krikbuzz.backend.entity.User;
import com.krikbuzz.backend.entity.Match;
import com.krikbuzz.backend.match.MatchFormat;
import com.krikbuzz.backend.support.IntegrationTestBase;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.util.Date;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class AuthSecurityIntegrationTest extends IntegrationTestBase {

    private String matchId;

    @BeforeEach
    void createMatch() {
        matchId = newScript().create(MatchFormat.T20);
    }

    // ---------------- health, signup, login ----------------

    @Test
    void healthIsPublic() throws Exception {
        Resp r = get("/api/health", null);
        assertThat(r.status()).isEqualTo(200);
        assertThat(r.body().get("status").asText()).isEqualTo("ok");
    }

    @Test
    void signupReturnsATokenAndAFanWithoutExposingThePassword() throws Exception {
        String email = "signup-" + System.nanoTime() + "@example.com";
        Resp r = post("/api/auth/signup", null, Map.of("name", "Test User", "email", email, "password", "password123"));

        assertThat(r.status()).isEqualTo(201);
        assertThat(r.body().get("token").asText()).isNotBlank();
        JsonNode user = r.body().get("user");
        assertThat(user.get("email").asText()).isEqualTo(email);
        assertThat(user.get("role").asText()).isEqualTo("FAN");
        assertThat(r.raw()).doesNotContain("password123").doesNotContain("\"password\"");
    }

    @Test
    void signupCannotSelectTheAdminRole() throws Exception {
        String email = "sneaky-" + System.nanoTime() + "@example.com";
        Resp r = post("/api/auth/signup", null,
                "{\"name\":\"Sneaky\",\"email\":\"" + email + "\",\"password\":\"password123\",\"role\":\"ADMIN\"}");

        assertThat(r.status()).isEqualTo(201);
        assertThat(r.body().get("user").get("role").asText()).isEqualTo("FAN");
    }

    @Test
    void duplicateEmailInvalidEmailAndShortPasswordAreRejected() throws Exception {
        Fan fan = signupFan("dup");
        assertThat(post("/api/auth/signup", null,
                Map.of("name", "Again", "email", fan.email(), "password", "password123")).status()).isEqualTo(409);
        assertThat(post("/api/auth/signup", null,
                Map.of("name", "Bad", "email", "not-an-email", "password", "password123")).status()).isEqualTo(400);
        assertThat(post("/api/auth/signup", null,
                Map.of("name", "Short", "email", "short-" + System.nanoTime() + "@example.com", "password", "123"))
                .status()).isEqualTo(400);
    }

    @Test
    void loginSucceedsWithTheRightPasswordAndFailsWithTheWrongOne() throws Exception {
        Fan fan = signupFan("login");

        Resp ok = post("/api/auth/login", null, Map.of("email", fan.email(), "password", "password123"));
        assertThat(ok.status()).isEqualTo(200);
        assertThat(ok.body().get("token").asText()).isNotBlank();
        assertThat(ok.body().get("user").get("role").asText()).isEqualTo("FAN");

        assertThat(post("/api/auth/login", null, Map.of("email", fan.email(), "password", "wrong-password"))
                .status()).isEqualTo(401);
        assertThat(post("/api/auth/login", null, Map.of("email", "nobody@example.com", "password", "password123"))
                .status()).isEqualTo(401);
    }

    // ---------------- JWT ----------------

    @Test
    void aValidTokenIsAcceptedAndMissingTamperedAndExpiredTokensAreRejected() throws Exception {
        Fan fan = signupFan("jwt");
        String path = "/api/matches/" + matchId + "/predictions/my";

        assertThat(get(path, fan.token()).status()).isEqualTo(200);
        assertThat(get(path, null).status()).isEqualTo(401);

        String tampered = fan.token().substring(0, fan.token().length() - 3) + "abc";
        assertThat(get(path, tampered).status()).isEqualTo(401);
        assertThat(get(path, "not.a.jwt").status()).isEqualTo(401);

        String expired = Jwts.builder()
                .subject(fan.email())
                .claim("role", "FAN")
                .issuedAt(new Date(System.currentTimeMillis() - 120_000))
                .expiration(new Date(System.currentTimeMillis() - 60_000))
                .signWith(Keys.hmacShaKeyFor(jwtSecret.getBytes(StandardCharsets.UTF_8)))
                .compact();
        assertThat(get(path, expired).status()).isEqualTo(401);
    }

    @Test
    void aTokenSignedWithAnotherKeyIsRejected() throws Exception {
        Fan fan = signupFan("forged");
        String forged = Jwts.builder()
                .subject(fan.email())
                .claim("role", "ADMIN")
                .issuedAt(new Date())
                .expiration(new Date(System.currentTimeMillis() + 600_000))
                .signWith(Keys.hmacShaKeyFor("a-completely-different-secret-key-0123456789".getBytes(StandardCharsets.UTF_8)))
                .compact();
        assertThat(get("/api/admin/simulator", forged).status()).isEqualTo(401);
    }

    // ---------------- roles ----------------

    private void assertStatuses(String method, String path, Object body, int anonymous, int fan, int admin)
            throws Exception {
        Fan f = signupFan("role");
        assertThat(request(method, path, null, body).status()).as("anonymous %s %s", method, path).isEqualTo(anonymous);
        assertThat(request(method, path, f.token(), body).status()).as("fan %s %s", method, path).isEqualTo(fan);
        assertThat(request(method, path, adminToken(), body).status()).as("admin %s %s", method, path).isEqualTo(admin);
    }

    @Test
    void publicReadEndpointsNeedNoLogin() throws Exception {
        assertStatuses("GET", "/api/matches", null, 200, 200, 200);
        assertStatuses("GET", "/api/matches/" + matchId + "/scorecard", null, 200, 200, 200);
        assertStatuses("GET", "/api/matches/" + matchId + "/balls?since=0", null, 200, 200, 200);
        assertStatuses("GET", "/api/matches/" + matchId + "/leaderboard", null, 200, 200, 200);
    }

    @Test
    void chatIsFanOnly() throws Exception {
        assertStatuses("POST", "/api/matches/" + matchId + "/chat", Map.of("text", "hello"), 401, 201, 403);
    }

    @Test
    void predictionsAreFanOnly() throws Exception {
        // an invalid bucket passes security for a fan (-> 400 validation) and is still 403 for an admin
        Map<String, Object> body = Map.of("innings", 1, "over", 0, "bucket", "9-9");
        assertStatuses("POST", "/api/matches/" + matchId + "/predictions", body, 401, 400, 403);
        assertStatuses("GET", "/api/matches/" + matchId + "/predictions/my", null, 401, 200, 403);
    }

    @Test
    void askNeedsAnyLogin() throws Exception {
        assertStatuses("POST", "/api/matches/" + matchId + "/ask", Map.of("question", "What is the score?"), 401, 200, 200);
    }

    @Test
    void adminEndpointsRejectFans() throws Exception {
        assertStatuses("GET", "/api/admin/simulator", null, 401, 403, 200);
        assertStatuses("POST", "/api/admin/matches/" + matchId + "/abandon", null, 401, 403, 200);
    }

    @Test
    void theSimulateEndpointOfTheContractIsAdminOnly() throws Exception {
        String path = "/api/matches/" + matchId + "/simulate";
        Fan fan = signupFan("sim");

        assertThat(post(path, null, null).status()).isEqualTo(401);
        assertThat(post(path, fan.token(), null).status()).isEqualTo(403);

        Resp admin = post(path + "?format=ODI", adminToken(), null);
        assertThat(admin.status()).as(admin.raw()).isEqualTo(200);
        assertThat(admin.body().get("format").asText()).isEqualTo("ODI");
        assertThat(admin.body().get("status").asText()).isEqualTo("UPCOMING");
        assertThat(matchJson(matchId).get("format").asText()).isEqualTo("ODI");
    }

    @Test
    void theBootstrapAdminHasTheAdminRole() throws Exception {
        Resp login = post("/api/auth/login", null, Map.of("email", ADMIN_EMAIL, "password", ADMIN_PASSWORD));
        assertThat(login.body().get("user").get("role").asText()).isEqualTo(User.Role.ADMIN.name());
    }

    @Test
    void unknownMatchesAre404() throws Exception {
        Match none = matchRepository.findById("does-not-exist").orElse(null);
        assertThat(none).isNull();
        assertThat(get("/api/matches/does-not-exist/scorecard", null).status()).isEqualTo(404);
    }
}