

# Krikbuzz Live

A real-time cricket match centre featuring a live scoreboard and full scorecard, ball-by-ball AI commentary, over-by-over predictions with a leaderboard, fan chat with AI moderation, **Ask the Match**, and OS-level Web Push wicket notifications (PWA).

A built-in simulator keeps the public `demo` match live continuously (T20, ODI, or Test), starting a fresh match 2–5 seconds after each match finishes.

### Technology Stack

- **Backend:** Java 21, Spring Boot, Spring Security (JWT), Spring Data JPA, PostgreSQL, Native WebSocket, Web Push (`nl.martijndwars:web-push` + Bouncy Castle).
- **Frontend:** React, Vite, Tailwind CSS, Axios, Service Worker (`public/sw.js`).
- **AI:** Google Gemini (`gemini-3.5-flash-lite`) for commentary, Ask the Match, and chat moderation, with deterministic fallbacks.
- **Load Testing:** Grafana k6.

See [ARCHITECTURE.md](ARCHITECTURE.md) for system design, data model, and failure handling.

---

## Table of Contents

1. [Features](#features)
2. [Repository Layout](#repository-layout)
3. [Quick Start](#quick-start-windows-powershell)
4. [Configuration](#configuration)
5. [API Reference](#api-reference)
6. [WebSocket](#websocket)
7. [Wicket Push Notifications](#wicket-push-notifications-web-push--pwa)
8. [Testing](#testing)
9. [Deployment](#deployment)
10. [Production Checklist](#production-checklist)
11. [Troubleshooting](#troubleshooting)
12. [Known Limitations](#known-limitations)

---

## Features

| Area | What it does |
|---|---|
| **Live Feed** | Every delivery is stored with a strictly increasing sequence number and pushed over WebSocket. |
| **Scorecard** | Batting, bowling, fall of wickets, extras, run rate, innings selector, and result banner. |
| **Match Lifecycle** | Supports `UPCOMING`, `LIVE`, `INNINGS_BREAK`, `COMPLETED`, `ABANDONED`, and `NO_RESULT` across T20, ODI, and Test rules. |
| **Match Cycles** | The `demo` match is permanent. Each match runs as an independent cycle with isolated balls, chat, predictions, and leaderboard while preserving match history. |
| **Reconnect** | Clients send their last sequence number (`seq`) and receive every missed ball in order before resuming live events. |
| **Predictions** | Fans predict runs per over using buckets (`0-5`, `6-10`, `11+`). Predictions lock when the over starts. Scoring: 10 points for an exact prediction and 3 points for an adjacent prediction. |
| **Fan Chat** | Real-time match-specific chat with a limit of 5 messages per 10 seconds per user (`429`). Uses keyword filtering and Gemini moderation (`422`). |
| **Ask the Match** | Answers are grounded strictly in database statistics. Unsupported questions are refused, and generated answers are checked against available facts. |
| **Wicket Push Alerts** | RFC 8030 / VAPID Web Push notifications are sent when a wicket is committed, even when the browser tab is closed. |
| **Admin** | Start or reset T20, ODI, and Test matches, change simulator speed, and abandon matches. |

---

## Repository Layout

```text
Krikbuzz/
├── backend/
│   └── backend/              # Spring Boot application (Maven)
├── frontend/
│   └── frontend/             # React + Vite application and Service Worker
├── load-tests/               # k6 load, WebSocket, chat, and reconnect scripts
├── README.md
└── ARCHITECTURE.md
```

---

## Quick Start (Windows PowerShell)

### Prerequisites

Install the following before running the project:

- JDK 21
- Maven
- Node.js 20+
- PostgreSQL 14+
- Grafana k6 (optional, for load testing)

### 1. Create Databases

Open PowerShell and create the application and test databases:

```powershell
psql -U postgres -c "CREATE DATABASE krikbuzz_db;"
psql -U postgres -c "CREATE DATABASE krikbuzz_test;"   # Tests only; tables use create-drop
```

### 2. Configure Environment Variables

Set the required environment variables in your current PowerShell session:

```powershell
$env:DB_USERNAME       = "postgres"
$env:DB_PASSWORD       = "<postgres password>"
$env:JWT_SECRET        = "<random string, 32+ characters>"
$env:ADMIN_EMAIL       = "admin@krikbuzz.com"
$env:ADMIN_PASSWORD    = "<strong password, 12+ characters>"
$env:GEMINI_API_KEY    = "<optional>"
$env:VAPID_PUBLIC_KEY  = "<optional — see Web Push section>"
$env:VAPID_PRIVATE_KEY = "<optional — see Web Push section>"
```

### 3. Start the Backend

Open the first terminal from the repository root:

```powershell
cd backend\backend
mvn spring-boot:run
```

Backend URL:

`http://localhost:8080`

### 4. Start the Frontend

Open a second terminal from the repository root:

```powershell
cd frontend\frontend
copy .env.example .env
npm install
npm run dev
```

Frontend URL:

`http://localhost:5173`

### 5. Access the Application

- Sign up through the UI to create a fan account.
- Log in using the configured `ADMIN_EMAIL` to access the admin panel at `/admin`.

---

## Configuration

All secrets come strictly from environment variables or application configuration. Never commit production secrets or `.env` files to source control.

### Environment Variables and Properties

| Variable / Property | Default | Purpose |
|---|---|---|
| `DB_URL` | `jdbc:postgresql://localhost:5432/krikbuzz_db` | PostgreSQL JDBC URL. |
| `DB_USERNAME`, `DB_PASSWORD` | `postgres` / empty | Database credentials. Required for database access. |
| `JWT_SECRET` | Development-only value | Required in production. Use a strong random value of at least 32 characters. |
| `JWT_EXPIRATION_MS` | `86400000` | JWT token lifetime in milliseconds (24 hours). |
| `ADMIN_EMAIL`, `ADMIN_PASSWORD`, `ADMIN_NAME` | Empty / empty / `Admin` | Creates or promotes the administrator on startup. |
| `GEMINI_API_KEY` | Empty | Without it, commentary, Ask the Match, and moderation use deterministic fallbacks. |
| `GEMINI_MODEL` | `gemini-3.5-flash-lite` | Gemini model identifier. |
| `GEMINI_TIMEOUT_MS` | `15000` | Timeout for individual Gemini requests. |
| `CORS_ALLOWED_ORIGINS` | `http://localhost:5173,http://127.0.0.1:5173` | Comma-separated list of allowed browser origins. |
| `SERVER_PORT` | `8080` | Backend HTTP port. |
| `SPRING_PROFILES_ACTIVE` | None | Set to `prod` to enable `ProductionConfigGuard`. |
| `PUSH_ENABLED` | `true` | Enables Web Push. Push remains inactive if `VAPID_PRIVATE_KEY` is blank. |
| `VAPID_PUBLIC_KEY`, `VAPID_PRIVATE_KEY` | Development public key / empty | ECDSA P-256 VAPID key pair for Web Push. Never commit the private key. |
| `VAPID_SUBJECT` | `mailto:admin@krikbuzz.com` | Contact `mailto:` address or `https://` URL. Do not use `localhost`. |
| `simulator.enabled` | `true` | Enables the match simulator. Disable when integrating a real live data feed. |
| `simulator.format` | `T20` | Default format for the `demo` match. |
| `simulator.speed` | `NORMAL` | Simulation speed: `NORMAL`, `FAST` (5x), or `TURBO` (20x). |
| `simulator.min-delay-ms` / `max-delay-ms` | `1500` / `2500` | Minimum and maximum delay between simulated balls. |
| `simulator.restart-delay-min-ms` / `max-ms` | `2000` / `5000` | Pause before starting the next match cycle. |
| `simulator.lease-ttl-ms` | `8000` | Duration of the single-simulator lease. |
| `chat.rate-limit.max-messages` / `window-seconds` | `5` / `10` | Per-user fan chat rate limit and time window. |
| `chat.moderation.ai-enabled` | `true` | Enables Gemini moderation alongside keyword filtering. |
| `ai.commentary.enabled` | `true` | Enables per-ball AI commentary. |
| Frontend `VITE_API_BASE_URL` | `http://localhost:8080` | Public backend API URL. |
| Frontend `VITE_WS_BASE_URL` | `ws://localhost:8080` | Public WebSocket URL. |
| Frontend `VITE_MATCH_ID` | `demo` | Default match identifier. |

### Production Safety Guard

When `SPRING_PROFILES_ACTIVE=prod` is enabled, `ProductionConfigGuard` **refuses to start** if unsafe configuration is detected, including:

- Default JWT signing secret.
- Blank or default database password.
- Localhost CORS origins.
- Hibernate `ddl-auto=create*` configuration.
- Weak administrator password.

This prevents the application from accidentally running in production with unsafe development settings.

### Recommended Production Properties

The following production-friendly settings are configured in `application.properties`:

```properties
server.shutdown=graceful
spring.lifecycle.timeout-per-shutdown-phase=20s
spring.jpa.hibernate.ddl-auto=update
spring.jpa.open-in-view=false
```

---

## API Reference

### Public Read Endpoints

| Endpoint | Description |
|---|---|
| `GET /api/health` | Application liveness check. |
| `GET /api/health/ready` | Application readiness check. |
| `GET /api/matches` | Retrieve available matches. |
| `GET /api/matches/{id}` | Retrieve match details. |
| `GET /api/matches/{id}/balls?since=N` | Retrieve deliveries after a given sequence number. |
| `GET /api/matches/{id}/balls?last=N` | Retrieve the latest N deliveries. |
| `GET /api/matches/{id}/scoreboard` | Retrieve the live scoreboard. |
| `GET /api/matches/{id}/scorecard?innings=N` | Retrieve the innings scorecard. |
| `GET /api/matches/{id}/leaderboard` | Retrieve the prediction leaderboard. |
| `GET /api/matches/{id}/chat?limit=N` | Retrieve recent chat messages. |
| `GET /api/matches/{id}/cycles` | Retrieve match cycles. |
| `GET /api/matches/{id}/cycles/{cycleId}` | Retrieve a specific match cycle. |

### Authentication and Application Endpoints

| Method | Endpoint | Access | Description |
|---|---|---|---|
| `POST` | `/api/auth/signup` | Public | Register a new fan account. Signup always creates a `FAN` role. |
| `POST` | `/api/auth/login` | Public | Authenticate and receive `{token, user}`. |
| `GET` | `/api/push/vapid-public-key` | Public | Retrieve Web Push status and the VAPID public key. |
| `POST` | `/api/push/subscribe` | Public | Register a browser push subscription using `{matchId, endpoint, keys: {p256dh, auth}}`. Returns `204 No Content`. |
| `DELETE` | `/api/push/subscribe?endpoint=&matchId=` | Public | Unsubscribe from one match, or all matches for an endpoint if `matchId` is omitted. Returns `204`. |
| `POST` | `/api/matches/{id}/predictions` | `FAN` | Submit an over prediction using `{innings, over, bucket}`. The over index is 0-based. |
| `GET` | `/api/matches/{id}/predictions/my` | `FAN` | Retrieve the user's predictions for the active match cycle. |
| `POST` | `/api/matches/{id}/chat` | `FAN` | Send a chat message. |
| `POST` | `/api/matches/{id}/ask` | Any authenticated user | Ask a question using `{question}` and receive `{answer}`. |
| `POST` | `/api/matches/{id}/simulate?format=` | `ADMIN` | Start a fresh simulated match. |
| `POST` | `/api/admin/matches/{id}/reset?format=` | `ADMIN` | Reset a match. |
| `POST` | `/api/admin/matches/{id}/abandon?noResult=` | `ADMIN` | Abandon a match. |
| `GET` | `/api/admin/simulator` | `ADMIN` | Retrieve simulator status. |
| `POST` | `/api/admin/simulator/speed?mode=` | `ADMIN` | Change simulator speed. |

### Chat Response Codes

| HTTP Status | Meaning |
|---|---|
| `201` | Message successfully accepted. |
| `400` | Invalid request. |
| `422` | Message rejected by moderation. |
| `429` | Rate limit exceeded. Includes the `Retry-After` header. |

### Standard Error Response

All API errors share a consistent JSON structure:

```json
{
  "timestamp": "...",
  "status": 400,
  "error": "...",
  "message": "...",
  "fieldErrors": {}
}
```

---

## WebSocket

### Connection Endpoint

```text
/ws?matchId=demo&since=<lastSeq>
```

The frontend connects to the WebSocket endpoint to receive real-time match updates.

### Supported Server Events

All server frames are JSON objects containing a `type` field.

| Event Type | Description |
|---|---|
| `ball` | New delivery with `seq`, `matchCycleId`, and `createdAtMs`. |
| `commentary` | AI-generated commentary associated with a delivery. |
| `chat` | New fan chat message. |
| `matchState` | Match lifecycle state change. |
| `new_match` | A new match cycle has started. |
| `match_completed` | Current match cycle has completed. |

### Reconnection and Replay

Krikbuzz supports reliable reconnection:

1. The client connects with its last received sequence number using `since`.
2. The backend retrieves all missed deliveries.
3. Missed deliveries are replayed in sequence order.
4. Once replay is complete, the client resumes receiving live events.

Replay is paginated and never mixes different match cycles. Sequence numbers continue increasing across match cycles.

---

## Wicket Push Notifications (Web Push / PWA)

Krikbuzz delivers OS-level alerts when a wicket falls using RFC 8030 / VAPID encryption, even when the browser tab is closed or the device is locked.

### How It Works

1. **Key discovery:** On page load, the React application calls `GET /api/push/vapid-public-key`. The `WicketAlertButton` automatically hides itself if push is disabled or unsupported by the browser.
2. **Subscription:** When a fan clicks **Wicket alerts**, the browser registers `/sw.js`, requests notification permission, creates a browser `PushSubscription`, and stores it through `POST /api/push/subscribe`.
3. **Commit-safe trigger:** `BallService.recordBall()` publishes `BallRecordedEvent`. `WicketPushService` listens on `TransactionPhase.AFTER_COMMIT`, ensuring alerts are sent only for committed wickets.
4. **Non-blocking delivery:** Encryption and dispatch run on a bounded daemon thread pool (`wicket-push`, 2–4 threads, queue capacity 500). HTTP requests and WebSocket broadcasts are not delayed by push delivery.
5. **Automatic cleanup:** Expired or revoked subscriptions returning HTTP `404` or `410 Gone` are automatically deleted from PostgreSQL.
6. **Client deduplication:** Notifications use `tag: wicket-${matchId}-${seq}` to prevent duplicates. Clicking a notification focuses an open Krikbuzz tab or opens `/match/{matchId}`.

### Generating VAPID Keys

Generate a fresh ECDSA P-256 key pair once using Node.js:

```powershell
npx web-push generate-vapid-keys
```

Set the generated keys as environment variables:

```powershell
$env:VAPID_PUBLIC_KEY  = "<generated public key>"
$env:VAPID_PRIVATE_KEY = "<generated private key>"
$env:VAPID_SUBJECT     = "mailto:admin@krikbuzz.com"
```

If you rotate the keys later, existing subscriptions are cryptographically bound to the previous key pair. Delete stale rows in `push_subscriptions`, or unsubscribe and re-subscribe in the browser.

**Important:**

- Never commit `VAPID_PRIVATE_KEY` to source control.
- `VAPID_SUBJECT` must be a valid `mailto:` address or `https://` URL.
- Do not use `localhost` as the subject; Apple APNs rejects it.
- If push is disabled or the VAPID keys are blank, the backend boots normally with push disabled.

### Outgoing Push Payload

Example notification payload:

```json
{
  "title": "WICKET! R. Verma is out",
  "body": "R. Verma (bowled) by T. Hall • Over 4.2",
  "matchId": "demo",
  "seq": 42,
  "url": "/match/demo"
}
```

### Browser and Mobile Support

| Platform | Support | Requirements |
|---|---|---|
| **Desktop (Chrome, Edge, Firefox, Safari)** | Full | `http://localhost` for local development; HTTPS in production. |
| **Android (Chrome, Edge, Firefox)** | Full (browser tab and installed PWA) | HTTPS required. Plain HTTP LAN IP addresses are blocked by browsers. |
| **iOS (Safari 16.4+)** | Installed PWA only | HTTPS, valid `manifest.webmanifest` with `"display": "standalone"`, and **Share → Add to Home Screen**. |

---

## Testing

### Unit and Integration Tests

Run the following commands in Windows PowerShell:

```powershell
cd backend\backend

$env:TEST_DB_URL = "jdbc:postgresql://localhost:5432/krikbuzz_test"
$env:TEST_DB_USERNAME = "postgres"
$env:TEST_DB_PASSWORD = "<postgres password>"
$env:REQUIRE_INTEGRATION_TESTS = "true"  # Fail instead of skipping if PostgreSQL is unreachable

mvn clean test
```

### Test Coverage

**1. Unit Tests**

Cover components that do not require a database:

- Cricket rules.
- Ball and match generators.
- AI clients.
- WebSocket back-pressure.
- Configuration guards.

**2. Integration Tests**

Tests matching the `*IntegrationTest` naming convention use:

- Real PostgreSQL (`krikbuzz_test`).
- Real HTTP requests.
- Real WebSocket connections.
- Controlled simulator sharing a single Spring `ApplicationContext`.

**3. Load Tests**

Grafana k6 load-testing scripts are available in:

`load-tests/README.md`

The load-testing suite covers:

- HTTP API load.
- WebSocket connections and message delivery.
- Fan chat.
- Client reconnection.

Supported load-test scenarios include 10, 25, 50, and 100 virtual users.

**Important:** Never mark a test run as passed based on memory or assumptions. Always inspect the actual test output and generated reports.

### Verifying Web Push Cleanup Locally

With the backend running and VAPID keys configured, register a fake FCM endpoint and wait for the next wicket:

```powershell
$body = @{
    matchId  = "demo"
    endpoint = "https://fcm.googleapis.com/fcm/send/fake-test-endpoint"
    keys     = @{
        p256dh = "BNcRdreALRFXTkOOUHK1EtK2wtaz5Ry4YfYCA_0QTpQtUbVlUls0VJXg7A8u-Ts1XbjhazAkj7I99e8QcYP7DkM="
        auth   = "tBHItJI5svbpez7KI4CCXg=="
    }
} | ConvertTo-Json -Depth 3

Invoke-RestMethod -Uri "http://localhost:8080/api/push/subscribe" -Method Post -ContentType "application/json" -Body $body
```

On the next wicket, confirm that the backend logs the automatic removal of the invalid subscription:

```text
INFO ... [wicket-push] c.k.backend.push.WicketPushService : Removing expired push subscription id=1
```

---

## Deployment

### 1. Build the Backend

From the backend directory:

```powershell
cd backend\backend
mvn -DskipTests package
```

### 2. Build the Frontend

From the frontend directory:

```powershell
cd frontend\frontend
npm run build
```

### 3. Configure Production Environment

Provide all required environment variables through a secure environment or secret-management system.

Never commit production secrets, private keys, or `.env` files to source control.

### 4. Configure the Reverse Proxy

Deploy the application behind a TLS-terminating reverse proxy that supports WebSocket upgrades.

Example Nginx configuration:

```nginx
location /ws {
    proxy_pass http://backend:8080;
    proxy_http_version 1.1;
    proxy_set_header Upgrade $http_upgrade;
    proxy_set_header Connection "upgrade";
    proxy_read_timeout 3600s;
}

location /api {
    proxy_pass http://backend:8080;
    client_max_body_size 64k;
}
```

### 5. Configure Health Checks

Krikbuzz provides two health endpoints:

| Endpoint | Purpose |
|---|---|
| `GET /api/health` | Liveness check. |
| `GET /api/health/ready` | Readiness check. |

The readiness endpoint returns `503` until PostgreSQL is reachable and the demo match is active.

### 6. Backend Instance Configuration

Run **a single backend instance** because the WebSocket hub and chat rate limiter currently use in-memory state.

Use graceful shutdown when restarting the backend.

---

## Production Checklist

Before deploying Krikbuzz to production, verify the following:

- [ ] Set `SPRING_PROFILES_ACTIVE=prod`.
- [ ] Configure a strong `JWT_SECRET`.
- [ ] Configure secure `DB_PASSWORD` and `ADMIN_PASSWORD`.
- [ ] Set `CORS_ALLOWED_ORIGINS` to the actual production domain.
- [ ] Enable HTTPS and `wss://` for all production traffic.
- [ ] Configure fresh `VAPID_PUBLIC_KEY` and `VAPID_PRIVATE_KEY`, with a valid `VAPID_SUBJECT`, or set `PUSH_ENABLED=false`.
- [ ] Configure `server.shutdown=graceful` and test graceful shutdown.
- [ ] Configure PostgreSQL backups and verify that database restoration works.
- [ ] Keep a separate `krikbuzz_test` database for CI testing only.
- [ ] Set `REQUIRE_INTEGRATION_TESTS=true` in CI.
- [ ] Configure reverse-proxy request size limits and rate limits for signup, Ask the Match, and `/api/push/subscribe`.
- [ ] Configure Gemini quota and billing alerts.
- [ ] Verify that deterministic fallbacks work when Gemini is unavailable.
- [ ] Configure centralized log collection.
- [ ] Set up alerts for application `ERROR` rates.
- [ ] Monitor `/api/health/ready`.
- [ ] Monitor ball delivery gaps exceeding 10 seconds.

---

## Troubleshooting

| Symptom | Likely Cause / Check |
|---|---|
| **No balls arriving** | Check `GET /api/admin/simulator`, inspect logs for `Simulator tick failed`, and verify `/api/health/ready`. |
| **Fans see stale data after a match change** | Clients receive the `new_match` event. A refresh should only be necessary if the WebSocket connection was disconnected for an entire match. |
| **Chat returns `429`** | Expected after 5 messages within 10 seconds. Check the `Retry-After` response header. |
| **AI features look plain** | Check whether `GEMINI_API_KEY` is missing, Gemini quota has been exceeded (`429`), or the circuit breaker is open for 30 seconds. Deterministic fallbacks are active by design. |
| **Integration tests are skipped** | PostgreSQL may be unreachable. Verify `TEST_DB_PASSWORD` and set `REQUIRE_INTEGRATION_TESTS=true` to make database unavailability fail the test run. |
| **Wicket alerts button is hidden** | Check whether push is disabled, VAPID keys are missing, or the page is not served over HTTPS. Inspect `GET /api/push/vapid-public-key`. |
| **Button shows "Alerts blocked"** | Browser notification permission was denied. Reset site permissions and reload. |
| **Push gateway returns `403`** | Check `VAPID_SUBJECT`. Use a valid `mailto:` address or `https://` URL, not `localhost`. |
| **Push works on desktop but not iOS** | The site may be open in regular Safari instead of an installed PWA. iOS requires a standalone manifest and Add to Home Screen. |

---

## Known Limitations

- **Single Backend Instance:** The WebSocket hub and chat rate limiter are currently maintained in memory. Redis Pub/Sub is planned for horizontal scaling.
- **Schema Migrations:** Database schema changes are currently managed through Hibernate `update` and `SchemaMigrator`. Flyway should be adopted before making destructive schema changes.
- **Public Endpoint Rate Limiting:** Signup, `/ask`, and `/api/push/subscribe` do not yet enforce application-level rate limits. Apply rate limiting at the reverse proxy.
- **WebSocket Origin Policy:** `/ws` accepts requests from any Origin because it serves public, read-only match data.
- **Gemini API Free-Tier Limits:** Per-ball commentary (24–40 balls/min at `NORMAL` speed), AI chat moderation, and `/ask` share the same project-level Gemini RPM/TPM/RPD quotas. Under the free tier (approximately 15 RPM on Flash-Lite), continuous simulation will regularly trigger `429` responses and fall back to deterministic commentary and moderation through the circuit breaker. Use a paid tier (Tier 1+) or disable `ai.commentary.enabled` for uninterrupted production traffic.

---

**Krikbuzz Live — Every Ball. Every Fan. Always Live.**

