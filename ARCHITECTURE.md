# 🏏 Krikbuzz Live: Architecture

> A real-time cricket match centre: ball-by-ball feed, scorecard, predictions, fan chat, AI commentary, wicket push alerts.

**Contents**
1. [At a glance](#1-at-a-glance)
2. [Goals and constraints](#2-goals-and-constraints)
3. [System context](#3-system-context)
4. [Deployment topology](#4-deployment-topology)
5. [Frontend architecture](#5-frontend-architecture)
6. [Backend modules](#6-backend-modules-comkrikbuzzbackend)
7. [Data model](#7-data-model)
8. [Match lifecycle and match cycles](#8-match-lifecycle-and-match-cycles)
9. [The ball pipeline (critical path)](#9-the-ball-pipeline-the-critical-path)
10. [Real time and reconnect](#10-real-time-and-reconnect)
11. [Simulator](#11-simulator)
12. [Predictions, leaderboard, chat](#12-predictions-leaderboard-chat)
13. [AI design](#13-ai-design)
14. [Wicket push notifications](#14-wicket-push-notifications)
15. [Security model](#15-security-model)
16. [Failure handling](#16-failure-handling)
17. [Scaling: what breaks first at 100,000 fans](#17-scaling-what-breaks-first-at-100000-fans)
18. [Key decisions and trade-offs](#18-key-decisions-and-trade-offs)
19. [Testing strategy](#19-testing-strategy)

---

## 1. At a glance

| Concern | How it is solved |
|---|---|
| Every fan sees every ball in under 1 s | Native WebSocket, one ordered send queue per session, broadcast only **after commit** |
| No missed or repeated ball after a disconnect | `since=<lastSeq>` replay, per-match lock for the replay-to-live handover, duplicate drop by `seq` |
| Correct scores | Everything derived from stored deliveries; ball + innings totals + state change in **one transaction** under a row lock |
| Always-live demo | Match cycles + simulator with a database lease; next match starts 2-5 s after the last |
| No invented statistics | Facts computed in SQL, keyword gate, answer guard, deterministic fallback |
| AI or third-party outage | Timeouts, circuit breaker, bounded pools; core flow never waits on them |
| Safe deployments | Production config guard, readiness probe, graceful shutdown, integrity tests |

```mermaid
flowchart LR
  A["🏏 Simulator<br/>or ball source"] --> B["💾 PostgreSQL<br/>source of truth"]
  B --> C["📡 WebSocket fan-out<br/>after commit"]
  B --> D["🧮 Scorecard, scoring,<br/>leaderboard"]
  B --> E["🤖 AI: commentary,<br/>Ask, moderation"]
  B --> F["🔔 Wicket push"]
  C --> G["📱 Fans"]
  D --> G
  E --> G
  F --> G
  classDef core fill:#16a34a,stroke:#166534,color:#fff
  class B core
```

## 2. Goals and constraints

- Every fan sees every ball within 1 second; a fan who loses connection catches up without missing or repeating a ball.
- The demo match `demo` is always live (a ball at least every 3 s, a new match 2-5 s after the last).
- Statistics are always derived from stored deliveries (the source of truth), never from AI.
- AI is an enhancement: when Gemini fails, the application keeps working with deterministic output.

## 3. System context

```mermaid
flowchart LR
  Fan[React app on phone/desktop] -- REST + JWT --> API
  Fan -- WebSocket /ws --> WS
  subgraph Backend [Spring Boot instance]
    API[REST controllers + Security]
    WS[WebSocket hub: sessions, per-session send queues]
    SVC[Services: lifecycle, balls, predictions, chat, scorecard, ask]
    SIM[Ball simulator - one lease owner]
    AI[Gemini client: timeout + circuit breaker]
    PUSH[Wicket push dispatcher: VAPID + bounded pool]
  end
  API --> SVC --> DB[(PostgreSQL)]
  SIM --> SVC
  SVC -- after-commit events --> WS
  SVC -- after-commit wicket event --> PUSH --> GW[(Push Gateways: FCM / APNs / Autopush)]
  SVC --> AI --> Gemini[(Gemini API)]
```

### Layered view

```mermaid
flowchart TB
  subgraph Client["📱 Client tier"]
    direction LR
    UI["React + Vite + Tailwind"]
    SOCK["Native WebSocket client<br/>auto-reconnect + replay"]
  end
  subgraph Edge["🛡️ Edge"]
    PROXY["Reverse proxy<br/>TLS, WS upgrade, body limit, rate limits"]
  end
  subgraph App["⚙️ Application tier (Spring Boot)"]
    direction LR
    WEB["Controllers<br/>+ JWT security + CORS"]
    DOMAIN["Domain services<br/>lifecycle, ball, scorecard,<br/>prediction, chat, ask"]
    RT["WebSocket hub"]
    BG["Background workers<br/>simulator, AI commentary,<br/>prediction scoring, push"]
  end
  subgraph Data["💾 Data tier"]
    PG[("PostgreSQL")]
  end
  subgraph Ext["🌐 External services"]
    direction LR
    GEM["Gemini API"]
    PUSHGW["Web Push gateways"]
  end
  UI --> PROXY
  SOCK --> PROXY
  PROXY --> WEB
  PROXY --> RT
  WEB --> DOMAIN --> PG
  BG --> DOMAIN
  DOMAIN --> RT
  BG --> GEM
  BG --> PUSHGW
  classDef data fill:#16a34a,stroke:#166534,color:#fff
  class PG data
```

## 4. Deployment topology

```mermaid
flowchart LR
  U["👥 Fans and admin<br/>mobile and desktop browsers"]
  subgraph Host["Server or container platform"]
    P["Reverse proxy<br/>TLS • WebSocket upgrade • request size limit"]
    FE["Static frontend<br/>(npm run build)"]
    BE["Spring Boot, 1 instance<br/>REST • WS hub • simulator • push"]
    DB[("PostgreSQL<br/>backups + test DB separate")]
  end
  G["Gemini API"]
  PG["Push gateways<br/>FCM, APNs, Autopush"]
  U -->|"HTTPS"| P
  U -->|"WSS /ws"| P
  P --> FE
  P -->|"/api and /ws"| BE
  BE --> DB
  BE -->|"HTTPS + API key header"| G
  BE -->|"Web Push + VAPID"| PG
  PROBE["Orchestrator probes<br/>GET /api/health (liveness)<br/>GET /api/health/ready (readiness)"] -.-> BE
```

Production notes: run **one** backend instance (see §17), graceful shutdown (`server.shutdown=graceful`), `SPRING_PROFILES_ACTIVE=prod` so the configuration guard rejects unsafe defaults, and a separate `krikbuzz_test` database for CI only.

## 5. Frontend architecture

```mermaid
flowchart TB
  subgraph Pages
    LOGIN["Login / Signup"]
    SCPAGE["Scorecard page<br/>default screen after login"]
    ADMIN["Admin dashboard<br/>start T20/ODI/Test, speed, reset"]
  end
  subgraph Tabs["Scorecard page tabs"]
    direction LR
    T1["Scorecard"]
    T2["Commentary"]
    T3["Predict"]
    T4["Leaderboard"]
    T5["Chat"]
    T6["Ask AI"]
  end
  subgraph Hooks
    UMS["useMatchSocket<br/>ball buffer, lastSeq, chat, match events"]
    USC["useScorecard<br/>latest + viewed innings, live reducer"]
  end
  subgraph Services
    APIJS["api.js<br/>Axios + JWT interceptor + error mapping"]
    WSJS["websocket.js<br/>reconnect with backoff, since = lastSeq"]
  end
  AUTH["AuthContext<br/>token, role, expiry timer"]

  SCPAGE --> Tabs
  SCPAGE --> UMS
  SCPAGE --> USC
  UMS --> WSJS
  UMS --> APIJS
  USC --> APIJS
  UMS -. "ball frames" .-> USC
  LOGIN --> AUTH
  ADMIN --> APIJS
  APIJS --> AUTH
  WSJS -->|"/ws"| BACKEND[("Backend")]
  APIJS -->|"/api"| BACKEND
```

How the UI stays correct:

```mermaid
sequenceDiagram
  participant UI as React page
  participant REST as REST API
  participant WS as WebSocket
  UI->>REST: GET scorecard (snapshot with lastSeq)
  UI->>WS: connect since = lastSeq
  loop each live ball
    WS-->>UI: ball frame (seq)
    Note over UI: drop if seq is not newer, apply to scorecard reducer
  end
  WS-->>UI: matchState / new_match / match_completed
  UI->>REST: refetch authoritative scorecard
  Note over UI: gap in seq, new innings, reconnect, or 60 s timer also triggers a refetch
  WS--xUI: connection lost
  UI->>WS: reconnect since = lastSeq (exponential backoff)
```

## 6. Backend modules (`com.krikbuzz.backend`)

| Package | Responsibility |
|---|---|
| `config`, `security` | Spring Security 6 stateless JWT filter, CORS, admin bootstrap, schema migrator, production guard |
| `entity`, `repository` | `User`, `Match`; Spring Data repositories |
| `match` | `MatchRules` (pure cricket rules), `MatchLifecycleService` (all state transitions), `MatchCycle`, `Innings`, admin and cycle controllers |
| `ball` | `Ball`, `BallService` (atomic delivery recording), events |
| `simulator` | `BallGenerator` (format profiles), `TeamRosters`, `BallSimulator` (state machine + lease), speed |
| `scorecard` | Scorecard computed from stored deliveries |
| `prediction`, `leaderboard` | Prediction locking, scoring, ranking |
| `chat` | Persistence, rate limit, moderation interface |
| `ai` | Gemini client, commentary, Ask the match, answer guard, AI moderation |
| `push` | Web Push (RFC 8030 / VAPID): `PushSubscription`, `PushSubscriptionController`, `WicketPushService` (`AFTER_COMMIT` async dispatcher), `WebPushProperties` |
| `websocket` | Session manager, handler (replay + live), broadcasters |
| `exception` | One error shape; client errors map to 4xx |

```mermaid
flowchart TB
  CTRL["Controllers<br/>auth, match, ball, scorecard, prediction,<br/>leaderboard, chat, ask, push, admin"]
  LIFE["match<br/>MatchLifecycleService + MatchRules"]
  BALL["ball<br/>BallService"]
  SIM["simulator<br/>BallSimulator, BallGenerator"]
  SC["scorecard"]
  PRED["prediction + leaderboard"]
  CHAT["chat"]
  AIP["ai"]
  PUSHP["push"]
  WSP["websocket"]
  REPO[("repositories → PostgreSQL")]

  CTRL --> LIFE
  CTRL --> BALL
  CTRL --> SC
  CTRL --> PRED
  CTRL --> CHAT
  CTRL --> AIP
  CTRL --> PUSHP
  SIM --> BALL
  SIM --> LIFE
  BALL --> LIFE
  BALL -. "BallRecordedEvent<br/>after commit" .-> WSP
  BALL -. "BallRecordedEvent" .-> PRED
  BALL -. "BallRecordedEvent" .-> AIP
  BALL -. "wicket event" .-> PUSHP
  LIFE -. "MatchStateChangedEvent" .-> WSP
  CHAT -. "ChatMessageSavedEvent" .-> WSP
  AIP -. "commentary frame" .-> WSP
  SC --> SIM
  LIFE --> REPO
  BALL --> REPO
  SC --> REPO
  PRED --> REPO
  CHAT --> REPO
  PUSHP --> REPO
  classDef bus stroke-dasharray: 4 3
```

Solid arrows are calls, dashed arrows are events published inside a transaction and delivered **after it commits**.

## 7. Data model

```mermaid
erDiagram
  matches ||--o{ match_cycles : "plays"
  matches ||--o{ push_subscriptions : "notifies"
  match_cycles ||--o{ innings : has
  match_cycles ||--o{ balls : has
  match_cycles ||--o{ predictions : has
  match_cycles ||--o{ chat_messages : has
  users ||--o{ predictions : makes
  users ||--o{ chat_messages : writes

  matches {
    string id PK "public id, always demo"
    string status
    string format
    string active_cycle_id FK
    bigint seq_counter "only grows"
    string simulator_owner "lease"
    timestamp simulator_lease_until
  }
  match_cycles {
    string id PK "matchCycleId"
    string match_id FK
    bigint cycle_number
    boolean active "one per match"
    string result
    text final_scorecard "JSON snapshot"
  }
  innings {
    bigint id PK
    string match_cycle_id FK
    int innings_number "unique per cycle"
    int total_runs
    int wickets
    int legal_balls
    boolean completed
  }
  balls {
    bigint id PK
    string match_id
    string match_cycle_id FK
    bigint seq "unique per match"
    int over_number
    int ball_number
    boolean legal_delivery
    string ai_commentary
  }
  predictions {
    bigint id PK
    bigint user_id FK
    string match_cycle_id FK
    int innings
    int over_number
    string bucket
    string status
  }
  chat_messages {
    bigint id PK
    bigint user_id FK
    string match_cycle_id FK
    string text
  }
  push_subscriptions {
    bigint id PK
    string match_id FK
    string endpoint "unique with match_id"
    string p256dh
    string auth
  }
```

- `matches`: the public match (`demo`): current status/format/innings/target/result, `active_cycle_id`, `seq_counter`, simulator lease columns.
- `match_cycles`: one row per match played; keeps result and a JSON final scorecard. A partial unique index guarantees **one active cycle per match**.
- `innings`: one row per innings that exists; totals are updated in the same transaction as each ball. Unique `(match_cycle_id, innings_number)`.
- `balls`: one row per delivery. Unique `(match_id, seq)`. Over/ball numbers count **legal** deliveries only.
- `predictions`: unique `(user_id, match_cycle_id, innings, over_number)`. `chat_messages`: indexed by cycle.
- `push_subscriptions`: browser Web Push endpoints and encryption keys (`p256dh`, `auth`) per match. Unique `(endpoint, match_id)`, indexed on `match_id`; expired subscriptions (`404`/`410`) are pruned automatically.
- Old cycles are never deleted; reads are scoped to the active cycle, history is exposed under `/cycles`.

## 8. Match lifecycle and match cycles

```mermaid
stateDiagram-v2
  [*] --> UPCOMING
  UPCOMING --> LIVE: toss, innings 1
  LIVE --> INNINGS_BREAK: innings ends (all out, overs, declaration)
  INNINGS_BREAK --> LIVE: next innings (target set)
  LIVE --> COMPLETED: result decided
  LIVE --> ABANDONED
  INNINGS_BREAK --> ABANDONED
  COMPLETED --> UPCOMING: new cycle after 2-5 s
```

`MatchRules` is a pure class (end of innings, targets, follow-on, results, ties, draws); it is unit-tested independently.
Limited-overs matches never get a third innings; Test allows four, follow-on and declarations; time limit is 450 overs.

### Format rules

```mermaid
flowchart LR
  subgraph LO["T20 and ODI"]
    direction TB
    L1["2 innings only"] --> L2["20 or 50 overs each"] --> L3["Innings 2 has a target = first total + 1"]
    L3 --> L4["Ends on: target reached, all out, overs done"]
  end
  subgraph TS["Test"]
    direction TB
    T1["Up to 4 innings"] --> T2["Follow-on if lead is 200 or more"] --> T3["Declarations (not in the last innings)"]
    T3 --> T4["Win, tie, or draw at 450 overs"]
  end
```

### Automatic restart (match cycles)

```mermaid
sequenceDiagram
  participant S as Simulator
  participant L as MatchLifecycleService
  participant D as PostgreSQL
  participant W as WebSocket hub
  participant F as Fans
  S->>D: read match (status COMPLETED)
  Note over S: wait 2-5 s after completion (immediately if the app was down longer)
  S->>L: startNewCycle(demo)
  L->>D: lock match row, no-op if a match is already running
  L->>D: old cycle active=false (history kept)
  L->>D: INSERT new cycle (fresh id, number+1), match reset to UPCOMING
  L-->>W: after commit: NEW_MATCH event
  W-->>F: new_match frame with new matchCycleId
  Note over F: UI clears balls, chat, predictions, leaderboard and shows 0/0
  S->>L: next ticks run the toss, then LIVE
```

Everything user-visible is read through the **active cycle id**, so the new match starts empty while history stays queryable.

## 9. The ball pipeline (the critical path)

The ball pipeline is the correctness boundary of Krikbuzz Live. A delivery is not considered live merely because the simulator generated it: it becomes authoritative only when `BallService` has validated it and committed the delivery, the innings aggregates, and any resulting lifecycle transition to PostgreSQL. Every downstream feature consumes that committed result.

### End-to-end delivery sequence

```mermaid
sequenceDiagram
  autonumber
  participant SIM as BallSimulator
  participant BS as BallService
  participant DB as PostgreSQL
  participant EVT as After-commit listeners
  participant WS as WebSocket hub
  participant FAN as Connected fans
  participant PRED as Prediction scorer
  participant AI as Commentary worker
  participant PUSH as Wicket push worker

  SIM->>BS: recordBall(matchId, delivery)
  activate BS
  BS->>DB: Begin transaction
  BS->>DB: SELECT match FOR UPDATE
  DB-->>BS: Locked match + active cycle
  BS->>BS: Validate LIVE status and current innings
  BS->>DB: Allocate next match-wide seq
  BS->>DB: INSERT delivery
  BS->>DB: Update innings totals and legal-ball count
  BS->>BS: Evaluate innings / match end
  opt Innings or match ended
    BS->>DB: Persist lifecycle transition and result
  end
  BS->>DB: COMMIT
  DB-->>BS: Commit successful
  deactivate BS

  Note over BS,EVT: Events are published only after the transaction commits
  BS-->>EVT: BallRecordedEvent
  EVT->>WS: Enqueue ball frame
  WS-->>FAN: Ordered ball frame (seq)
  EVT->>PRED: Schedule over scoring when eligible
  EVT->>AI: Enqueue commentary generation
  opt Delivery is a wicket
    EVT->>PUSH: Enqueue wicket notification
  end
  opt AI commentary completes later
    AI-->>DB: Persist commentary for this delivery
    AI-->>WS: Publish commentary frame
    WS-->>FAN: Commentary frame
  end
```

### Transaction: the authoritative write

```mermaid
flowchart TD
  A(["recordBall(delivery)"]) --> TX["Begin database transaction"]
  TX --> LOCK["Lock matches row<br/>SELECT ... FOR UPDATE"]
  LOCK --> CHECK{"Match is LIVE<br/>and innings is current?"}
  CHECK -- "No" --> REJECT["Reject with 409<br/>no delivery is written"]
  CHECK -- "Yes" --> VALIDATE["Validate delivery against<br/>current match / innings rules"]
  VALIDATE --> SEQ["Allocate next match-wide seq<br/>from seq_counter"]
  SEQ --> INSERT["Insert immutable delivery row"]
  INSERT --> TOTALS["Update innings aggregate<br/>runs, wickets, legal balls"]
  TOTALS --> RULES["Evaluate end-of-innings<br/>and end-of-match rules"]
  RULES --> TRANS{"Lifecycle transition needed?"}
  TRANS -- "Yes" --> UPDATE["Persist innings break,<br/>next innings or final result"]
  TRANS -- "No" --> COMMIT["Commit transaction"]
  UPDATE --> COMMIT
  COMMIT --> EVENT["Publish after-commit events"]
  EVENT --> DONE(["Return committed delivery"])
  INSERT -. "Any write / rule failure" .-> ROLLBACK["ROLLBACK"]
  TOTALS -. "Any write / rule failure" .-> ROLLBACK
  UPDATE -. "Any write / rule failure" .-> ROLLBACK
  ROLLBACK --> FAIL(["No ball, totals, seq increment<br/>or broadcast is committed"])
  classDef bad fill:#fee2e2,stroke:#b91c1c,color:#7f1d1d
  classDef good fill:#dcfce7,stroke:#166534,color:#14532d
  class REJECT,ROLLBACK,FAIL bad
  class COMMIT,EVENT,DONE good
```

The transaction performs these operations in order:

1. **Serialize writers.** Lock the `matches` row for the public match. Ball recording, prediction creation, and lifecycle transitions use the same match-level serialization point.
2. **Validate the target.** Confirm that the match is `LIVE`, the supplied cycle is the active cycle, and the delivery belongs to the current innings. Reject stale or out-of-order writes rather than attaching them to a new cycle.
3. **Allocate the sequence.** Increment the match-wide `seq_counter` while holding the lock and assign that value to the delivery. The counter is not reset when a new match cycle starts.
4. **Persist the delivery.** Insert the ball with its `match_id`, `match_cycle_id`, sequence, innings/over/ball position, delivery legality, runs, extras, wicket data and commentary fallback/source fields as applicable to the model.
5. **Update the innings aggregate.** Apply batter/team runs, extras, wickets and legal-ball count. Only legal deliveries advance the over's legal-ball count; wides and no-balls do not.
6. **Apply cricket rules.** Evaluate whether the innings has ended and, if so, persist the innings-break or next-innings transition. If the match is decided, persist the completed state, result and final scorecard for the cycle.
7. **Commit once.** The delivery, sequence increment, innings totals and lifecycle changes either all commit or all roll back.

### After commit: independent consumers

```mermaid
flowchart TB
  COMMIT(["PostgreSQL transaction committed"]) --> EVENT["BallRecordedEvent"]
  EVENT --> WS["WebSocket broadcaster<br/>enqueue only; do not wait for sockets"]
  EVENT --> SCORE["Prediction scorer<br/>separate transaction when over completes"]
  EVENT --> COMMENT["Commentary worker<br/>bounded executor + timeout"]
  EVENT --> WICKET{"Wicket delivery?"}
  WICKET -- "Yes" --> PUSH["Wicket push worker<br/>bounded executor"]
  WICKET -- "No" --> END["No push work"]
  WS --> FAN["Fans receive ball frame"]
  COMMENT --> AIRES{"AI reply available?"}
  AIRES -- "Yes" --> SAVE["Persist commentary once"]
  AIRES -- "No / timeout / quota" --> FALLBACK["Use deterministic fallback"]
  SAVE --> CFRAME["Publish commentary frame"]
  FALLBACK --> CFRAME
  CFRAME --> FAN2["Fans receive commentary later"]
```

- **WebSocket:** publish the committed ball promptly. The broadcaster enqueues the frame into each session's bounded, ordered queue; it does not wait for a slow client to finish writing.
- **Predictions:** when the over completes (six legal balls) or the innings ends, score eligible pending predictions in a separate transaction. Scoring is idempotent: only rows still in `PENDING` are changed.
- **AI commentary:** enqueue work on its bounded executor. The ball frame does not wait for Gemini. Persist the generated or deterministic fallback commentary and publish a separate commentary frame later.
- **Wicket push:** only for a wicket delivery, enqueue the notification after commit on the dedicated bounded push pool. Push gateway latency or failure cannot delay the feed.
- **Lifecycle events:** if the delivery ended an innings or match, publish the corresponding state event after commit. Match-cycle restart remains the responsibility of `MatchLifecycleService` and the simulator loop (§8 and §11).

### Ordering and consistency guarantees

| Guarantee | Mechanism |
|---|---|
| One authoritative order per match | Match-row lock and monotonically increasing `seq_counter` |
| No partially applied delivery | Ball, innings totals and lifecycle transition share one transaction |
| No fan sees rolled-back data | WebSocket and other side effects run after commit |
| No sequence reuse across cycles | `seq_counter` belongs to `matches`, not `match_cycles` |
| Correct overs | Legal-ball count is maintained separately from delivery count |
| Slow consumers are isolated | Per-session bounded send queues; slow sessions are dropped and replay on reconnect |
| Optional services cannot block scoring | Prediction, AI and push work run after commit, independently |
| Commentary cannot change match facts | Scoreboard and statistics are derived from stored deliveries, never AI text |

### Failure boundaries

- **Before commit:** any validation, insert, aggregate-update or lifecycle failure rolls back the transaction. There is no committed ball and no after-commit broadcast.
- **After commit:** the ball remains authoritative even if WebSocket delivery, Gemini, prediction scoring or push delivery fails. These are downstream effects and must not reverse the committed score.
- **Disconnected fan:** the client reconnects with `since=<lastSeq>` and replays persisted deliveries for the active cycle; it drops duplicate sequence numbers (§10).
- **AI unavailable:** the bounded worker uses deterministic commentary fallback. AI failure does not stop the simulator or delay the ball.
- **Push unavailable:** log the delivery failure and continue; prune subscriptions only when the gateway reports an expired endpoint (`404`/`410`).
- **Application restart:** reconstruct match and innings state from PostgreSQL. The simulator resumes from the persisted active cycle and lease (§11).

The match-row lock is also what makes prediction locking deterministic: a prediction request and the first delivery of its over cannot pass one another. Whichever obtains the lock first determines whether the prediction is accepted; once the first ball is recorded, the over is closed to new predictions.

## 10. Real time and reconnect

- Each socket has a **bounded, ordered send queue** (virtual thread per session). Broadcasting only enqueues, so a stuck client cannot delay others; a client more than 2000 frames behind is dropped.
- On connect with `since=N` the server: clamps `N` to the last issued seq, pages stored balls of the **active cycle** to the client (outside any lock), then takes the per-match lock only to send the small remainder and register the session. Live balls use the same lock, so they cannot overtake the replay. Each session tracks its last delivered seq (drops duplicates) and fills gaps from the database.
- Frames: `ball`, `commentary`, `chat`, `matchState`, `new_match`, `match_completed`. Clients drop duplicates by `seq` and clear their view on a new `matchCycleId`.

### Reconnect replay

```mermaid
sequenceDiagram
  participant C as Client
  participant H as WebSocket handler
  participant D as PostgreSQL
  participant K as Per-match lock
  C->>H: connect /ws?matchId=demo&since=N
  H->>D: clamp N to last issued seq
  loop pages of 500 (no lock held)
    H->>D: balls after lastSeq in the ACTIVE cycle
    H-->>C: ball frames in ascending seq
  end
  H->>K: acquire
  H->>D: remaining balls after lastSeq
  H-->>C: remainder (queued, ordered)
  H->>K: register session, release
  Note over H,C: live broadcasts take the same lock, so they cannot overtake the replay
  H-->>C: live ball frames continue, duplicates dropped by session lastSeq
```

### Why a slow fan cannot hurt the others

```mermaid
flowchart LR
  BC["Broadcaster thread<br/>(after commit)"] --> ENQ{"enqueue to each session<br/>(never blocks)"}
  ENQ --> Q1["Session A queue"] --> S1["sender thread A"] --> C1["📱 fast fan"]
  ENQ --> Q2["Session B queue<br/>stuck client"] --> S2["sender thread B<br/>blocked"] --> C2["📱 stalled"]
  Q2 -->|"more than 2000 pending"| DROP["session dropped<br/>fan reconnects and replays"]
  classDef bad fill:#fee2e2,stroke:#b91c1c,color:#7f1d1d
  class S2,C2,DROP bad
```

## 11. Simulator

- One loop per JVM; a **database lease** on the match row (`simulator_owner`, `simulator_lease_until`, renewed each tick) guarantees only one instance generates balls. A crashed owner's lease expires after the TTL and another instance takes over.
- State comes from the database every tick (`UPCOMING` toss, `LIVE` deliver, `INNINGS_BREAK` wait, finished: schedule the restart), so a restart of the application resumes exactly where the match was.
- `BallGenerator`: per-format profiles (T20, ODI, Test), powerplay/middle/death phases, chase pressure from the required rate, strike rotation, one bowler per over, realistic extras and dismissals.

```mermaid
flowchart TD
  TICK(["Tick every 1.5-2.5 s<br/>(scaled by speed)"]) --> LEASE{"Hold the<br/>simulator lease?"}
  LEASE -- "no" --> WAIT["wait 1 s, retry"]
  LEASE -- "yes" --> STATUS{"Match status<br/>from the database"}
  STATUS -- "UPCOMING" --> TOSS["Random toss<br/>start innings 1"]
  STATUS -- "LIVE" --> BALL["Generate one delivery<br/>record via BallService"]
  STATUS -- "INNINGS_BREAK" --> BREAK["After the break:<br/>start next innings"]
  STATUS -- "COMPLETED / ABANDONED / NO_RESULT" --> RESTART["After 2-5 s:<br/>start a new match cycle"]
  TOSS --> NEXT
  BALL --> NEXT
  BREAK --> NEXT
  RESTART --> NEXT
  WAIT --> NEXT
  NEXT(["schedule next tick"]) --> TICK
  BALL -. "error" .-> REBUILD["drop in-memory state,<br/>rebuild from the database"]
  REBUILD --> NEXT
```

### Single owner and failover

```mermaid
sequenceDiagram
  participant A as Instance A
  participant B as Instance B
  participant D as matches row (lease)
  A->>D: acquire lease (ttl 8 s)
  D-->>A: granted
  B->>D: acquire lease
  D-->>B: refused (A is alive)
  loop every tick
    A->>D: renew lease
    A->>D: record ball
  end
  Note over A: A crashes (lease not released)
  Note over D: lease expires after the TTL
  B->>D: acquire lease
  D-->>B: granted
  B->>D: rebuild innings state from balls, continue the sequence
```

A normal shutdown releases the lease immediately, so a restart takes over at once.

## 12. Predictions, leaderboard, chat

- Predictions: validated against the match status and the format's over count, locked by the existence of any ball of that over, scored in a separate transaction when the over completes (6th legal ball or the innings ends). Scoring is idempotent (rows are locked, only `PENDING` rows change).
- Leaderboard: one aggregate query per active cycle; ties share a rank.
- Chat: per-user sliding-window limiter (5 per 10 s) **before** moderation so floods cannot spend AI quota; moderation = keyword filter, then Gemini; saved and broadcast only after acceptance. Messages carry the cycle id.

### Prediction: lock and score

```mermaid
sequenceDiagram
  participant Fan
  participant P as PredictionService
  participant D as PostgreSQL
  participant B as BallService
  participant Sc as Scorer (after commit)
  Fan->>P: POST predict innings 1, over 5, bucket 6-10
  P->>D: lock match row
  P->>D: any ball of over 5 or later in this cycle?
  alt none yet
    P->>D: INSERT prediction (unique per user, cycle, innings, over)
    P-->>Fan: 201
  else over already started
    P-->>Fan: 409 closed
  end
  B->>D: first ball of over 5 (waits for the same lock)
  Note over P,B: the lock orders the two, so a prediction can never be accepted after the first ball
  B-->>Sc: after commit, 6th legal ball or innings end
  Sc->>D: lock PENDING rows, sum runs+extras of the over
  Sc->>D: 10 points exact bucket, 3 adjacent, 0 otherwise, status SCORED
```

### Chat pipeline

```mermaid
flowchart TD
  IN(["POST /chat"]) --> AUTH{"FAN role?"}
  AUTH -- "no" --> E401["401 / 403"]
  AUTH -- "yes" --> VAL{"1-500 chars,<br/>not blank?"}
  VAL -- "no" --> E400["400"]
  VAL -- "yes" --> RATE{"under 5 messages<br/>in 10 s?"}
  RATE -- "no" --> E429["429 + Retry-After"]
  RATE -- "yes" --> KW{"keyword filter"}
  KW -- "abusive" --> E422["422"]
  KW -- "ok" --> GEM{"Gemini verdict"}
  GEM -- "BLOCK" --> E422
  GEM -- "ALLOW, unclear or unavailable" --> SAVE["Save with matchCycleId<br/>(own transaction)"]
  SAVE --> OUT["After commit:<br/>chat frame to fans of that match"]
  classDef bad fill:#fee2e2,stroke:#b91c1c,color:#7f1d1d
  classDef good fill:#dcfce7,stroke:#166534,color:#14532d
  class E401,E400,E429,E422 bad
  class SAVE,OUT good
```

## 13. AI design

| Feature | Grounding | Failure behaviour |
|---|---|---|
| Commentary | Prompt contains only that delivery's fields | Runs on its own bounded pool after commit; fallback line stored; never delays the ball |
| Ask the match | Facts computed in SQL inside one snapshot; a keyword gate refuses unsupported topics; the answer is checked by `AnswerGuard` (numbers and names must appear in the facts) | Falls back to a deterministic answer built from the same facts |
| Moderation | Keyword filter first (deterministic), then Gemini | Gemini failure or unclear verdict: keyword result applies (fail open for unclear, abuse still blocked by keywords) |

`GeminiClient`: key in a header (never logged), per-call timeout, circuit breaker (3 consecutive failures opens for 30 s), safety blocks treated as a verdict not a failure.

### Ask the match: how invention is prevented

```mermaid
flowchart TD
  Q(["Fan question"]) --> GATE{"Topic gate:<br/>score, scorer, wickets, overs,<br/>run rate, last over, recent balls?"}
  GATE -- "no" --> REFUSE["Refusal text<br/>(Gemini is never called)"]
  GATE -- "yes" --> FACTS["Facts computed in SQL<br/>one snapshot, active cycle only"]
  FACTS --> NODATA{"Any deliveries yet?"}
  NODATA -- "no" --> NONE["No deliveries recorded yet"]
  NODATA -- "yes" --> LLM["Gemini phrases the facts<br/>low temperature, timeout, circuit breaker"]
  LLM --> OK{"Reply received?"}
  OK -- "no" --> FALLBACK
  OK -- "yes" --> GUARD{"AnswerGuard:<br/>every number and name<br/>appears in the facts?"}
  GUARD -- "no" --> FALLBACK["Deterministic answer<br/>built from the same facts"]
  GUARD -- "yes" --> ANSWER(["Answer"])
  FALLBACK --> ANSWER
  classDef safe fill:#dcfce7,stroke:#166534,color:#14532d
  class FACTS,FALLBACK,GUARD safe
```

### Commentary never blocks the feed

```mermaid
sequenceDiagram
  participant B as BallService
  participant F as Fans
  participant C as Commentary worker (bounded pool)
  participant G as Gemini
  B-->>F: ball frame (immediately after commit)
  B-->>C: BallRecordedEvent (enqueue, returns at once)
  C->>G: one-line prompt with that delivery only
  alt reply in time
    G-->>C: text (sanitised, max 220 chars)
  else timeout, 429, malformed or circuit open
    C->>C: deterministic fallback line
  end
  C->>C: compare-and-set into balls.ai_commentary (once)
  C-->>F: commentary frame
```

### Circuit breaker

```mermaid
stateDiagram-v2
  [*] --> Closed
  Closed --> Closed: success resets the failure count
  Closed --> Open: 3 consecutive failures (timeout, 5xx, 429, empty reply)
  Open --> Closed: 30 s elapsed, calls allowed again
  Open --> Open: calls skipped, fallbacks served
  note right of Closed
    A safety-blocked prompt is a verdict,
    not a failure, and never opens the circuit
  end note
```

## 14. Wicket push notifications

Push alerts are sent to subscribed browsers when a wicket is recorded. They run entirely **after the ball transaction commits**, on a bounded pool, so a slow push gateway can never delay a ball.

```mermaid
sequenceDiagram
  participant Br as Browser (Push API)
  participant API as PushSubscriptionController
  participant D as PostgreSQL
  participant B as BallService
  participant P as WicketPushService (wicket-push pool, 2-4 threads, queue 500)
  participant G as Push gateway (FCM / APNs / Autopush)
  Br->>API: GET /api/push/vapid-public-key
  Br->>API: POST /api/push/subscribe (endpoint, p256dh, auth, matchId)
  API->>D: UPSERT push_subscriptions (unique endpoint + match)
  Note over B: a wicket delivery is committed
  B-->>P: after-commit wicket event
  P->>D: load subscriptions of the match
  loop each subscription
    P->>G: encrypted Web Push signed with VAPID
    alt 201 accepted
      G-->>Br: notification shown
    else 404 or 410 Gone
      P->>D: delete the expired subscription
    else other error
      P->>P: log and continue
    end
  end
```

Isolation guarantees: bounded queue and threads (live traffic is unaffected), `AFTER_COMMIT` (no alert for a rolled-back ball), automatic pruning of dead endpoints.

## 15. Security model

- Stateless JWT (HS256); roles FAN and ADMIN enforced in the filter chain; signup can only create FAN; admin from environment at startup.
- BCrypt password hashes; validation on every request body; one error shape without stack traces.
- Public: reads of match data, `/api/push/vapid-public-key`, `/api/push/subscribe`. Authenticated: Ask. FAN only: predict, chat. ADMIN only: `/api/admin/**`, `/simulate`.
- CORS restricted to configured origins; `/ws` is read-only public data and allows any origin.
- Production guard refuses unsafe defaults when `prod` is active.

```mermaid
flowchart LR
  R(["HTTP request"]) --> CORS["CorsFilter<br/>configured origins only"]
  CORS --> JWT["JwtAuthenticationFilter<br/>valid Bearer token sets the user,<br/>bad token is ignored"]
  JWT --> AUTHZ{"AuthorizationFilter<br/>route rules"}
  AUTHZ -- "not logged in" --> U401["401"]
  AUTHZ -- "wrong role" --> F403["403"]
  AUTHZ -- "allowed" --> CTRL["Controller → service"]
  CTRL -- "exception" --> ADV["Exception advices<br/>ApiException, client errors (4xx),<br/>validation, generic"]
  ADV --> ERR["One JSON error shape<br/>no stack traces"]
  classDef bad fill:#fee2e2,stroke:#b91c1c,color:#7f1d1d
  class U401,F403 bad
```

| Access | Endpoints |
|---|---|
| 🌍 Public | health and readiness, match reads (scoreboard, scorecard, balls, leaderboard, chat history, cycles), signup, login, `/ws`, push public key and subscribe |
| 🔑 Any logged-in user | `POST /ask` |
| 🏏 FAN only | predictions (create and own list), `POST /chat` |
| 🛡️ ADMIN only | `/api/admin/**`, `POST /api/matches/{id}/simulate` |

## 16. Failure handling

| Failure | Behaviour |
|---|---|
| Database blip | Hikari replaces dead connections; the simulator rebuilds state from the database on the next tick; no half-written ball (single transaction) |
| Gemini down, slow or out of quota | Fallbacks; circuit breaker; ball flow unaffected |
| Expired/revoked push subscription | `404`/`410 Gone` from push gateway deletes the row automatically; bounded `wicket-push` pool (2–4 threads, queue 500) isolates delivery from live traffic |
| Client disconnects abruptly | Session removed on close or failed send; others unaffected |
| Application restart | Resumes the active cycle; a finished match restarts immediately |
| Two instances start | Lease allows one simulator; (WebSocket fan-out is still single-instance, see below) |
| Rollback of a ball | No row, no sequence gap, no broadcast |

```mermaid
flowchart LR
  CORE["🎯 Core flow<br/>ball → database → fans"]
  CORE --- G1["Gemini fails"] --> R1["deterministic commentary,<br/>Ask answer, keyword moderation"]
  CORE --- G2["Push gateway fails"] --> R2["log, prune dead endpoints,<br/>ball unaffected"]
  CORE --- G3["Database connection lost"] --> R3["pool reconnects,<br/>simulator rebuilds state"]
  CORE --- G4["Slow or dead client"] --> R4["bounded queue,<br/>session dropped, others unaffected"]
  CORE --- G5["App crash or restart"] --> R5["state from database,<br/>lease expires, match resumes or restarts"]
  classDef core fill:#16a34a,stroke:#166534,color:#fff
  classDef ok fill:#dcfce7,stroke:#166534,color:#14532d
  class CORE core
  class R1,R2,R3,R4,R5 ok
```

## 17. Scaling: what breaks first at 100,000 fans

1. **Fan-out on one node.** Every ball is serialised to every session from one JVM; memory (queues, sockets) and CPU grow linearly.
   Fix: stateless WebSocket nodes fed by Redis pub/sub (publish after commit), simulator leader via the existing lease.
2. **REST polling.** Clients refresh scoreboard, scorecard and match state every 15-60 s; scorecard reloads a whole innings. At 100k fans this hits PostgreSQL first.
   Fix: serve snapshots from a cache refreshed on each ball, push state over the socket, put a CDN/edge cache on public GETs.
3. **Connection pool and per-ball transactions** (default pool of 10) under heavy replay or burst reconnects: size the pool, cap replay pages, add read replicas.
4. **Gemini quota and cost:** keep commentary asynchronous with the circuit breaker; rate-limit Ask per user.
5. **Chat limiter in memory:** move to Redis when running several instances.

```mermaid
flowchart TB
  subgraph NOW["Today: one instance"]
    direction LR
    N1["📱 all fans"] --> N2["Spring Boot<br/>REST + WS hub + simulator + push"] --> N3[("PostgreSQL")]
  end
  subgraph TARGET["Target: horizontal scale (roadmap)"]
    direction LR
    T0["📱 fans"] --> LB["Load balancer<br/>sticky not required"]
    LB --> W1["WS node 1"]
    LB --> W2["WS node 2"]
    LB --> W3["WS node N"]
    LEAD["Simulator leader<br/>(DB lease)"] --> PUB["publish after commit"]
    PUB --> RED[("Redis pub/sub<br/>+ snapshot cache<br/>+ chat limiter")]
    RED --> W1
    RED --> W2
    RED --> W3
    LEAD --> TDB[("PostgreSQL<br/>+ read replica")]
    W1 --> CACHE["cached scoreboard and<br/>scorecard snapshots"]
    CACHE --> RED
  end
  NOW -. "evolves into" .-> TARGET
  classDef road stroke-dasharray: 5 3
  class TARGET road
```

## 18. Key decisions and trade-offs

- **Row lock instead of optimistic retries:** one match has one writer at a time; simplicity and strict ordering beat parallel inserts.
- **Cycles instead of deleting data:** history, auditing and safe restarts; every table that is user-visible is scoped by `match_cycle_id`.
- **AFTER_COMMIT broadcasting:** fans never see a ball that was rolled back.
- **Deterministic fallbacks everywhere AI is used:** correctness does not depend on a third party.
- **`ddl-auto=update` + `SchemaMigrator`:** fast to build; Flyway is the recommended next step before destructive schema changes.

## 19. Testing strategy

Pure rule tests, generator tests, mock-based service tests, real PostgreSQL integration tests (HTTP + WebSocket + simulator on isolated matches), whole-database integrity audits, fault injection (killing database connections, abrupt socket drops, crashed simulator lease), fake-Gemini HTTP server tests, and k6 load tests (10–100 VUs across WebSocket, chat, API, and reconnect). Integration tests can be forced to fail instead of skip with `REQUIRE_INTEGRATION_TESTS=true`.

```mermaid
flowchart BT
  U["🧪 Unit tests, no database<br/>MatchRules, generator, answer guard, Gemini failure modes,<br/>WebSocket back-pressure, production config guard, readiness"]
  I["🧩 Integration tests, real PostgreSQL<br/>auth and roles, scorecard maths, lifecycle, predictions,<br/>chat, WebSocket replay, cycle isolation, push"]
  X["💥 Fault injection<br/>kill DB connections, drop sockets abruptly,<br/>crashed simulator lease, two simulators on one match"]
  A["🧾 Whole-database audits<br/>orphans, totals vs balls, seq gaps,<br/>one active cycle, constraints"]
  L["🚀 k6 load tests<br/>10 / 50 / 100 users: WebSocket, chat, API, reconnect"]
  U --> I --> X --> A --> L
  classDef base fill:#dcfce7,stroke:#166534,color:#14532d
  class U base
```

### Integration test harness

```mermaid
flowchart LR
  subgraph JVM["Test JVM"]
    TB["IntegrationTestBase<br/>shared Spring context, random port,<br/>refuses non-test databases"]
    MS["MatchScript<br/>deterministic scripted deliveries<br/>through the real BallService"]
    WC["WsTestClient<br/>records frames with arrival time"]
    SIM2["Fast BallSimulator<br/>on throw-away matches"]
  end
  TB --> APP["Spring Boot application"]
  MS --> APP
  WC -->|"/ws"| APP
  SIM2 --> APP
  APP --> TDB[("krikbuzz_test<br/>create-drop")]
  FAKE["Fake Gemini HTTP server<br/>429, 503, malformed, slow"] --> APP
  classDef db fill:#16a34a,stroke:#166534,color:#fff
  class TDB db
```