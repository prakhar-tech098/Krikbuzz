# Krikbuzz Live

A real-time cricket match centre featuring a live scoreboard and full scorecard, ball-by-ball AI commentary, over-by-over predictions with a leaderboard, fan chat with AI moderation, **Ask the Match**, and OS-level Web Push wicket notifications (PWA).

A built-in simulator keeps the public `demo` match live continuously while the backend is running (T20, ODI, or Test), starting a fresh match 2–5 seconds after each match finishes.

## Technology Stack

- **Backend:** Java 21, Spring Boot, Spring Security (JWT), Spring Data JPA, PostgreSQL, Native WebSocket, Web Push (`nl.martijndwars:web-push` + Bouncy Castle).
- **Frontend:** React, Vite, Tailwind CSS, Axios, Service Worker (`public/sw.js`).
- **AI:** Google Gemini (`gemini-3.5-flash-lite`) for commentary, Ask the Match, and chat moderation, with deterministic fallbacks.
- **Load Testing:** Grafana k6.

See [ARCHITECTURE.md](./ARCHITECTURE.md) for system design, data model, architecture diagrams, and failure handling.

---

## Live Demo & Test Logins

| What                  | Link                                                                                |
| --------------------- | ----------------------------------------------------------------------------------- |
| **Live app**          | [Krikbuzz Live](https://krikbuzz-live-omega-liart.vercel.app/)                      |
| **Backend readiness** | [Backend Health Check](https://krikbuzz-backend-be55.onrender.com/api/health/ready) |

### Test Fan Account

| Field    | Value              |
| -------- | ------------------ |
| Email    | `test@example.com` |
| Password | `test1234`         |
| Role     | `FAN`              |

This is a shared, public demo account. Fan signup is also open on the live app.

Production admin credentials are intentionally kept out of Git and are available on request. Local development uses separately configured environment variables.

**Hosting note:** The backend runs on Render Free. After 15 minutes without incoming traffic, the service spins down. The first request after an idle period may take approximately 50–60 seconds or longer while the backend wakes up.

---

## Table of Contents

1. [Live Demo & Test Logins](#live-demo--test-logins)
2. [Features](#features)
3. [Repository Layout](#repository-layout)
4. [Quick Start](#quick-start-windows-powershell)
5. [Configuration](#configuration)
6. [API Reference](#api-reference)
7. [WebSocket](#websocket)
8. [Wicket Push Notifications](#wicket-push-notifications-web-push--pwa)
9. [Testing](#testing)
10. [Deployment Guide](#deployment-guide)
11. [Production Checklist](#production-checklist)
12. [Troubleshooting](#troubleshooting)
13. [Known Limitations](#known-limitations)

---

## Features

| Area                   | What it does                                                                                                                                                                                | Status                                                                    |
| ---------------------- | ------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------- | ------------------------------------------------------------------------- |
| **Live Feed**          | Every delivery is stored with a strictly increasing sequence number and pushed over WebSocket.                                                                                              | Live                                                                      |
| **Scorecard**          | Batting, bowling, fall of wickets, extras, run rate, innings selector, and result banner.                                                                                                   | Live                                                                      |
| **Match Lifecycle**    | Supports `UPCOMING`, `LIVE`, `INNINGS_BREAK`, `COMPLETED`, `ABANDONED`, and `NO_RESULT` across T20, ODI, and Test rules.                                                                    | Live                                                                      |
| **Match Cycles**       | The `demo` match is permanent. Each match runs as an independent cycle with isolated balls, chat, predictions, and leaderboard while preserving match history.                              | Live                                                                      |
| **Reconnect**          | Clients send their last sequence number (`seq`) and receive every missed ball in order before resuming live events.                                                                         | Live                                                                      |
| **Predictions**        | Fans predict runs per over using buckets (`0-5`, `6-10`, `11+`). Predictions lock when the over starts. Scoring: 10 points for an exact prediction and 3 points for an adjacent prediction. | Live                                                                      |
| **Fan Chat**           | Real-time match-specific chat with a limit of 5 messages per 10 seconds per user (`429`). Uses keyword filtering and Gemini moderation (`422`).                                             | Live (Gemini moderation free-tier limited; keyword filter remains active) |
| **Ask the Match**      | Answers are grounded strictly in database statistics. Unsupported questions are refused, and generated answers are checked against available facts.                                         | Live (Free-tier limited; deterministic fallback active)                   |
| **AI Commentary**      | Gemini-generated commentary for each delivery.                                                                                                                                              | Live (Free-tier limited; deterministic fallback active)                   |
| **Wicket Push Alerts** | Web Push notifications are sent when a wicket is committed, even when the browser tab is closed.                                                                                            | Live                                                                      |
| **Admin**              | Start or reset T20, ODI, and Test matches, change simulator speed, and abandon matches.                                                                                                     | Live (admin login required)                                               |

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

| Variable / Property                               | Default                                        | Purpose                                                                            |
| ------------------------------------------------- | ---------------------------------------------- | ---------------------------------------------------------------------------------- |
| `DB_URL`                                          | `jdbc:postgresql://localhost:5432/krikbuzz_db` | PostgreSQL JDBC URL.                                                               |
| `DB_USERNAME`, `DB_PASSWORD`                      | `postgres` / empty                             | Database credentials. Required for database access.                                |
| `JWT_SECRET`                                      | Development-only value                         | Required in production. Use a strong random value of at least 32 characters.       |
| `JWT_EXPIRATION_MS`                               | `86400000`                                     | JWT token lifetime in milliseconds (24 hours).                                     |
| `ADMIN_EMAIL`, `ADMIN_PASSWORD`, `ADMIN_NAME`     | Empty / empty / `Admin`                        | Creates or promotes the administrator on startup.                                  |
| `GEMINI_API_KEY`                                  | Empty                                          | Without it, commentary, Ask the Match, and moderation use deterministic fallbacks. |
| `GEMINI_MODEL`                                    | `gemini-3.5-flash-lite`                        | Gemini model identifier.                                                           |
| `GEMINI_TIMEOUT_MS`                               | `15000`                                        | Timeout for individual Gemini requests.                                            |
| `CORS_ALLOWED_ORIGINS`                            | `http://localhost:5173,http://127.0.0.1:5173`  | Comma-separated list of allowed browser origins.                                   |
| `PORT`, `SERVER_PORT`                             | `8080`                                         | Backend HTTP port. `PORT` takes priority, then `SERVER_PORT`, then `8080`.         |
| `SPRING_PROFILES_ACTIVE`                          | None                                           | Set to `prod` to enable `ProductionConfigGuard`.                                   |
| `PUSH_ENABLED`                                    | `true`                                         | Enables Web Push. Push remains inactive if `VAPID_PRIVATE_KEY` is blank.           |
| `VAPID_PUBLIC_KEY`, `VAPID_PRIVATE_KEY`           | Development public key / empty                 | ECDSA P-256 VAPID key pair for Web Push. Never commit the private key.             |
| `VAPID_SUBJECT`                                   | `mailto:admin@krikbuzz.com`                    | Contact `mailto:` address or `https://` URL. Do not use `localhost`.               |
| `simulator.enabled`                               | `true`                                         | Enables the match simulator. Disable when integrating a real live data feed.       |
| `simulator.format`                                | `T20`                                          | Default format for the `demo` match.                                               |
| `simulator.speed`                                 | `NORMAL`                                       | Simulation speed: `NORMAL`, `FAST` (5x), or `TURBO` (20x).                         |
| `simulator.min-delay-ms` / `max-delay-ms`         | `1500` / `2500`                                | Minimum and maximum delay between simulated balls.                                 |
| `simulator.restart-delay-min-ms` / `max-ms`       | `2000` / `5000`                                | Pause before starting the next match cycle.                                        |
| `simulator.lease-ttl-ms`                          | `8000`                                         | Duration of the single-simulator lease.                                            |
| `chat.rate-limit.max-messages` / `window-seconds` | `5` / `10`                                     | Per-user fan chat rate limit and time window.                                      |
| `chat.moderation.ai-enabled`                      | `true`                                         | Enables Gemini moderation alongside keyword filtering.                             |
| `ai.commentary.enabled`                           | `true`                                         | Enables per-ball AI commentary.                                                    |
| Frontend `VITE_API_BASE_URL`                      | `http://localhost:8080`                        | Public backend API URL.                                                            |
| Frontend `VITE_WS_BASE_URL`                       | `ws://localhost:8080`                          | Public WebSocket URL.                                                              |
| Frontend `VITE_MATCH_ID`                          | `demo`                                         | Default match identifier.                                                          |

### Production Safety Guard

When `SPRING_PROFILES_ACTIVE=prod` is enabled, `ProductionConfigGuard` refuses to start if unsafe configuration is detected, including:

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

| Endpoint                                    | Description                                        |
| ------------------------------------------- | -------------------------------------------------- |
| `GET /api/health`                           | Application liveness check.                        |
| `GET /api/health/ready`                     | Application readiness check.                       |
| `GET /api/matches`                          | Retrieve available matches.                        |
| `GET /api/matches/{id}`                     | Retrieve match details.                            |
| `GET /api/matches/{id}/balls?since=N`       | Retrieve deliveries after a given sequence number. |
| `GET /api/matches/{id}/balls?last=N`        | Retrieve the latest N deliveries.                  |
| `GET /api/matches/{id}/scoreboard`          | Retrieve the live scoreboard.                      |
| `GET /api/matches/{id}/scorecard?innings=N` | Retrieve the innings scorecard.                    |
| `GET /api/matches/{id}/leaderboard`         | Retrieve the prediction leaderboard.               |
| `GET /api/matches/{id}/chat?limit=N`        | Retrieve recent chat messages.                     |
| `GET /api/matches/{id}/cycles`              | Retrieve match cycles.                             |
| `GET /api/matches/{id}/cycles/{cycleId}`    | Retrieve a specific match cycle.                   |

### Authentication and Application Endpoints

| Method   | Endpoint                                    | Access                 | Description                                                                                                       |
| -------- | ------------------------------------------- | ---------------------- | ----------------------------------------------------------------------------------------------------------------- |
| `POST`   | `/api/auth/signup`                          | Public                 | Register a new fan account. Signup always creates a `FAN` role.                                                   |
| `POST`   | `/api/auth/login`                           | Public                 | Authenticate and receive `{token, user}`.                                                                         |
| `GET`    | `/api/push/vapid-public-key`                | Public                 | Retrieve Web Push status and the VAPID public key.                                                                |
| `POST`   | `/api/push/subscribe`                       | Public                 | Register a browser push subscription using `{matchId, endpoint, keys: {p256dh, auth}}`. Returns `204 No Content`. |
| `DELETE` | `/api/push/subscribe?endpoint=&matchId=`    | Public                 | Unsubscribe from one match, or all matches for an endpoint if `matchId` is omitted. Returns `204`.                |
| `POST`   | `/api/matches/{id}/predictions`             | `FAN`                  | Submit an over prediction using `{innings, over, bucket}`. The over index is 0-based.                             |
| `GET`    | `/api/matches/{id}/predictions/my`          | `FAN`                  | Retrieve the user's predictions for the active match cycle.                                                       |
| `POST`   | `/api/matches/{id}/chat`                    | `FAN`                  | Send a chat message.                                                                                              |
| `POST`   | `/api/matches/{id}/ask`                     | Any authenticated user | Ask a question using `{question}` and receive `{answer}`.                                                         |
| `POST`   | `/api/matches/{id}/simulate?format=`        | `ADMIN`                | Start a fresh simulated match.                                                                                    |
| `POST`   | `/api/admin/matches/{id}/reset?format=`     | `ADMIN`                | Reset a match.                                                                                                    |
| `POST`   | `/api/admin/matches/{id}/abandon?noResult=` | `ADMIN`                | Abandon a match.                                                                                                  |
| `GET`    | `/api/admin/simulator`                      | `ADMIN`                | Retrieve simulator status.                                                                                        |
| `POST`   | `/api/admin/simulator/speed?mode=`          | `ADMIN`                | Change simulator speed.                                                                                           |

### Chat Response Codes

| HTTP Status | Meaning                                                 |
| ----------- | ------------------------------------------------------- |
| `201`       | Message successfully accepted.                          |
| `400`       | Invalid request.                                        |
| `422`       | Message rejected by moderation.                         |
| `429`       | Rate limit exceeded. Includes the `Retry-After` header. |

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

| Event Type        | Description                                                 |
| ----------------- | ----------------------------------------------------------- |
| `ball`            | New delivery with `seq`, `matchCycleId`, and `createdAtMs`. |
| `commentary`      | AI-generated commentary associated with a delivery.         |
| `chat`            | New fan chat message.                                       |
| `matchState`      | Match lifecycle state change.                               |
| `new_match`       | A new match cycle has started.                              |
| `match_completed` | Current match cycle has completed.                          |

### Reconnection and Replay

Krikbuzz supports reliable reconnection:

1. The client connects with its last received sequence number using `since`.
2. The backend retrieves all missed deliveries.
3. Missed deliveries are replayed in sequence order.
4. Once replay is complete, the client resumes receiving live events.

Replay is paginated and never mixes different match cycles. Sequence numbers continue increasing across match cycles.

---

## Wicket Push Notifications (Web Push / PWA)

Krikbuzz delivers OS-level alerts when a wicket falls using Web Push with VAPID authentication and encrypted payloads, even when the browser tab is closed or the device is locked.

The implementation uses:

- **RFC 8030:** Generic Event Delivery Using HTTP Push.
- **RFC 8291:** Message Encryption for Web Push.
- **RFC 8292:** Voluntary Application Server Identification (VAPID).

### How It Works

1. **Key discovery:** On page load, the React application calls `GET /api/push/vapid-public-key`. The `WicketAlertButton` automatically hides itself if push is disabled or unsupported by the browser.
2. **Subscription:** When a fan clicks **Wicket alerts**, the browser registers `/sw.js`, requests notification permission, creates a browser `PushSubscription`, and stores it through `POST /api/push/subscribe`.
3. **Commit-safe trigger:** `BallService.recordBall()` publishes `BallRecordedEvent`. `WicketPushService` listens on `TransactionPhase.AFTER_COMMIT`, ensuring alerts are sent only for committed wickets.
4. **Non-blocking delivery:** Encryption and dispatch run on a bounded daemon thread pool (`wicket-push`, 2–4 threads, queue capacity 500). HTTP requests and WebSocket broadcasts are not delayed by push delivery.
5. **Automatic cleanup:** Expired or revoked subscriptions returning HTTP `404` or `410 Gone` are automatically deleted from PostgreSQL.
6. **Client deduplication:** Notifications use `tag: wicket-${matchId}-${seq}` to prevent duplicates. Clicking a notification focuses an open Krikbuzz tab or opens `/match/{matchId}`. Before showing a popup, `public/sw.js` checks `client.visibilityState === "visible"` and suppresses the OS notification while any Krikbuzz tab is visible.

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
- Do not use `localhost` as the subject; some push services reject it.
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

| Platform                                    | Support                              | Requirements                                                                                            |
| ------------------------------------------- | ------------------------------------ | ------------------------------------------------------------------------------------------------------- |
| **Desktop (Chrome, Edge, Firefox, Safari)** | Full                                 | `http://localhost` for local development; HTTPS in production.                                          |
| **Android (Chrome, Edge, Firefox)**         | Full (browser tab and installed PWA) | HTTPS required. Plain HTTP LAN IP addresses are blocked by browsers.                                    |
| **iOS (Safari 16.4+)**                      | Installed PWA only                   | HTTPS, valid `manifest.webmanifest` with `"display": "standalone"`, and **Share → Add to Home Screen**. |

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

## Deployment Guide

Krikbuzz uses a free-tier deployment stack consisting of **Neon** (managed PostgreSQL), **Render** (Spring Boot backend, WebSockets, and match simulator), and **Vercel** (React + Vite frontend and Service Worker).

For system design and detailed architecture diagrams, see [ARCHITECTURE.md](./ARCHITECTURE.md).

### Deployment Architecture

```mermaid
flowchart LR
    U["Browser + Service Worker"]
    V["Vercel<br/>React + Vite frontend"]
    R["Render<br/>Spring Boot + simulator"]
    N[("Neon<br/>PostgreSQL")]
    P["Browser Push Service"]

    V -->|"Static app and sw.js"| U
    U -->|"HTTPS REST"| R
    U <-->|"WSS /ws"| R
    R -->|"JDBC over TLS"| N
    R -->|"Web Push"| P
    P -->|"Wicket alert"| U
```

> **Free-tier cold start:** Render Free web services spin down after 15 minutes without incoming traffic. The backend is therefore not continuously available. The next request wakes the service, which may take approximately 50–60 seconds or longer. The match simulator does not run while the service is spun down, so no new balls or wicket alerts are produced during that period.

Deploy in this order: database, VAPID keys, backend, frontend, then CORS synchronization and verification.

If you do not have your Vercel domain yet, use a temporary HTTPS origin in Step 3 and update it after deployment.

### 1. Database Setup (Neon PostgreSQL)

1. Create a free project in [Neon](https://neon.tech/) and keep the default `neondb` database.

2. Open the **Connection Details** panel and copy the PostgreSQL connection string:

   ```text
   postgresql://<DB_USERNAME>:<DB_PASSWORD>@<NEON_HOST>/neondb?sslmode=require
   ```

3. Split it into three separate values for Spring Boot:

   | Variable      | Value                                                                |
   | ------------- | -------------------------------------------------------------------- |
   | `DB_URL`      | `jdbc:postgresql://<NEON_HOST>/neondb?sslmode=require`               |
   | `DB_USERNAME` | `<DB_USERNAME>` (for example, `neondb_owner`)                        |
   | `DB_PASSWORD` | Only the password between `:` and `@`, not the whole PostgreSQL URI. |

**Important:** If the database password contains special characters, use the actual password provided by Neon rather than copying its URL-encoded representation into `DB_PASSWORD`.

### 2. Generate VAPID Keys

Web Push wicket alerts need a matching public/private VAPID key pair. Generate it once, locally:

```bash
npx web-push generate-vapid-keys
```

Save both keys for Step 3.

To deploy without notifications, set:

```env
PUSH_ENABLED=false
```

See [Wicket Push Notifications](#wicket-push-notifications-web-push--pwa) for key rotation and platform support.

### 3. Backend Deployment (Render)

1. Open [Render](https://render.com/).

2. Click **New → Web Service** and connect your GitHub repository.

3. Select the **Docker** runtime.

4. Set **Root Directory** to:

   ```text
   backend/backend
   ```

5. Render builds the application using the Dockerfile in `backend/backend/Dockerfile` with Java 21.

#### Backend Environment Variables

In Render, open the **Environment** tab and add:

| Variable                 | Example / Format                                       | Required        | Notes                                                                                        |
| ------------------------ | ------------------------------------------------------ | --------------- | -------------------------------------------------------------------------------------------- |
| `PORT`                   | Set by Render                                          | No              | The backend reads `PORT` first, then `SERVER_PORT`, then `8080`. No need to add it manually. |
| `SPRING_PROFILES_ACTIVE` | `prod`                                                 | Yes             | Enables the production profile and `ProductionConfigGuard`.                                  |
| `DB_URL`                 | `jdbc:postgresql://<neon-host>/neondb?sslmode=require` | Yes             | Must include the `jdbc:` prefix and `sslmode=require`.                                       |
| `DB_USERNAME`            | `neondb_owner`                                         | Yes             | Neon database username.                                                                      |
| `DB_PASSWORD`            | `<neon-password-only>`                                 | Yes             | Password only, not the full connection string.                                               |
| `CORS_ALLOWED_ORIGINS`   | `https://your-app.vercel.app`                          | Yes             | HTTPS origin with no trailing slash and no localhost.                                        |
| `JWT_SECRET`             | `<32+-char-random-secret>`                             | Yes             | Signs fan and admin JWT tokens.                                                              |
| `ADMIN_EMAIL`            | `admin@krikbuzz.com`                                   | Yes             | Admin dashboard login email.                                                                 |
| `ADMIN_PASSWORD`         | `<strong-unique-password>`                             | Yes             | Use at least 12 characters. Never commit real values.                                        |
| `GEMINI_API_KEY`         | `<your-gemini-api-key>`                                | Optional        | Enables Gemini-powered AI features; deterministic fallbacks apply without it.                |
| `PUSH_ENABLED`           | `true`                                                 | Optional        | Set to `true` for Web Push wicket alerts, `false` to disable.                                |
| `VAPID_PUBLIC_KEY`       | `<generated-public-key>`                               | If push enabled | Must match `VAPID_PRIVATE_KEY`.                                                              |
| `VAPID_PRIVATE_KEY`      | `<generated-private-key>`                              | If push enabled | Keep secret; never expose it in the frontend.                                                |
| `VAPID_SUBJECT`          | `mailto:admin@krikbuzz.com`                            | If push enabled | Must be a valid `mailto:` address or HTTPS URL.                                              |

6. Under **Settings → Health Checks**, set the **Health Check Path** to:

   ```text
   /api/health/ready
   ```

7. Click **Save Changes** / **Deploy** and wait until the logs show:

   ```text
   Started BackendApplication
   ```

   The service badge should turn **Live**.

8. Verify the backend directly in your browser:

   **Readiness check:**

   ```text
   https://<your-render-service>.onrender.com/api/health/ready
   ```

   Expected response:

   ```json
   {
     "database": "up",
     "simulator": "running",
     "status": "ready"
   }
   ```

   **Live scoreboard:**

   ```text
   https://<your-render-service>.onrender.com/api/matches/demo/scoreboard
   ```

   This should return live match JSON that advances while the backend and simulator are running.

### 4. Frontend Deployment (Vercel)

1. Open [Vercel](https://vercel.com/).

2. Click **Add New → Project** and import your GitHub repository.

3. Configure the following build settings:

   | Setting          | Value               |
   | ---------------- | ------------------- |
   | Root Directory   | `frontend/frontend` |
   | Framework Preset | `Vite`              |
   | Build Command    | `npm run build`     |
   | Output Directory | `dist`              |
   | Install Command  | `npm install`       |

4. Make sure `frontend/frontend/vercel.json` exists with the following content, so client-side routes such as `/admin` and push notification links do not return a 404 on refresh:

   ```json
   {
     "rewrites": [
       {
         "source": "/(.*)",
         "destination": "/index.html"
       }
     ]
   }
   ```

   Vercel serves static files such as `/sw.js` and `/assets/*` before applying rewrites.

5. Expand **Environment Variables** and add:

   | Variable            | Example / Format                             | Notes                                               |
   | ------------------- | -------------------------------------------- | --------------------------------------------------- |
   | `VITE_API_BASE_URL` | `https://<your-render-service>.onrender.com` | HTTPS backend URL, no trailing slash.               |
   | `VITE_WS_BASE_URL`  | `wss://<your-render-service>.onrender.com`   | Secure WebSocket (`wss://`) URL, no trailing slash. |
   | `VITE_MATCH_ID`     | `demo`                                       | Default match loaded on startup.                    |

   Vite reads environment variables at build time. Redeploy the frontend after changing them.

6. Click **Deploy** and copy the production domain Vercel assigns, for example:

   ```text
   https://<your-app>.vercel.app
   ```

### 5. Synchronize CORS and Verify End-to-End

1. If Vercel assigned a different domain from the placeholder used in Step 3, return to Render → **Environment**.
2. Update `CORS_ALLOWED_ORIGINS` to your exact Vercel URL without a trailing slash.
3. Click **Save Changes** so Render restarts the backend.

Open the live Vercel URL in an **Incognito** window and verify the following:

- **API and WebSocket:** Open DevTools (`F12`) → Console and check for CORS errors. Under Network → WS, verify that `/ws` connects with `101 Switching Protocols` and live balls are received.
- **SPA routing:** Refreshing `/admin` loads the application instead of a Vercel 404.
- **Web Push:** DevTools → Application → Service Workers shows `sw.js` activated. Wicket alerts trigger when the tab is hidden or minimized and are suppressed while it is visible.

### Self-Hosted Deployment (Alternative)

Use these steps if you host Krikbuzz on your own server instead of Render and Vercel.

#### 1. Build the Backend

From the repository root:

```powershell
cd backend\backend
mvn -DskipTests package
```

#### 2. Build the Frontend

From the repository root:

```powershell
cd frontend\frontend
npm run build
```

#### 3. Configure Production Environment

Provide all required environment variables through a secure environment or secret-management system.

Never commit production secrets, private keys, or `.env` files to source control.

#### 4. Configure the Reverse Proxy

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

#### 5. Configure Health Checks

Krikbuzz provides two health endpoints:

| Endpoint                | Purpose          |
| ----------------------- | ---------------- |
| `GET /api/health`       | Liveness check.  |
| `GET /api/health/ready` | Readiness check. |

The readiness endpoint returns `503` until PostgreSQL is reachable and the demo match is active.

#### 6. Backend Instance Configuration

Run a single backend instance because the WebSocket hub and chat rate limiter currently use in-memory state.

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

| Symptom                                      | Likely Cause / Check                                                                                                                                                            |
| -------------------------------------------- | ------------------------------------------------------------------------------------------------------------------------------------------------------------------------------- |
| **No balls arriving**                        | Check `GET /api/admin/simulator`, inspect logs for `Simulator tick failed`, and verify `/api/health/ready`.                                                                     |
| **Fans see stale data after a match change** | Clients receive the `new_match` event. A refresh should only be necessary if the WebSocket connection was disconnected for an entire match.                                     |
| **Chat returns `429`**                       | Expected after 5 messages within 10 seconds. Check the `Retry-After` response header.                                                                                           |
| **AI features look plain**                   | Check whether `GEMINI_API_KEY` is missing, Gemini quota has been exceeded (`429`), or the circuit breaker is open for 30 seconds. Deterministic fallbacks are active by design. |
| **Integration tests are skipped**            | PostgreSQL may be unreachable. Verify `TEST_DB_PASSWORD` and set `REQUIRE_INTEGRATION_TESTS=true` to make database unavailability fail the test run.                            |
| **Wicket alerts button is hidden**           | Check whether push is disabled, VAPID keys are missing, or the page is not served over HTTPS. Inspect `GET /api/push/vapid-public-key`.                                         |
| **Button shows "Alerts blocked"**            | Browser notification permission was denied. Reset site permissions and reload.                                                                                                  |
| **Push gateway returns `403`**               | Check `VAPID_SUBJECT`. Use a valid `mailto:` address or HTTPS URL, not `localhost`.                                                                                             |
| **Push works on desktop but not iOS**        | The site may be open in regular Safari instead of an installed PWA. iOS requires a standalone manifest and Add to Home Screen.                                                  |
| **First request takes a long time**          | Render Free may have spun down the backend after inactivity. Wait for the service to wake up and retry.                                                                         |
| **WebSocket disconnects after inactivity**   | The backend may have spun down or restarted. Check the browser's reconnection behaviour and verify that missed deliveries are recovered using the sequence number.              |

---

## Known Limitations

- **Free-Tier Hosting:** On Render Free, the backend and match simulator stop after 15 minutes without incoming traffic, so the `demo` match is not live around the clock. The first request after inactivity can take approximately 50–60 seconds or longer. See the [Deployment Guide](#deployment-guide).
- **Single Backend Instance:** The WebSocket hub and chat rate limiter are currently maintained in memory. Redis Pub/Sub is planned for horizontal scaling.
- **Schema Migrations:** Database schema changes are currently managed through Hibernate `update` and `SchemaMigrator`. Flyway should be adopted before making destructive schema changes.
- **Public Endpoint Rate Limiting:** Signup, `/ask`, and `/api/push/subscribe` do not yet enforce application-level rate limits. Apply rate limiting at the reverse proxy.
- **WebSocket Origin Policy:** `/ws` accepts requests from any Origin because it serves public, read-only match data.
- **Gemini API Free-Tier Limits:** Per-ball commentary, AI chat moderation, and `/ask` share the same project-level Gemini RPM/TPM/RPD quotas. Continuous simulation can exceed available quotas, causing `429` responses and deterministic fallbacks through the circuit breaker. For higher usage, configure an appropriate paid tier or disable `ai.commentary.enabled` for uninterrupted non-AI commentary.

---

**Krikbuzz Live — Every Ball. Every Fan. Always Live.**
