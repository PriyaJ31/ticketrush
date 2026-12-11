# Architecture

## System overview

```mermaid
flowchart LR
    WEB[React web app] -->|REST /api and STOMP /ws| API
    API[Spring Boot API] --> PG[(PostgreSQL)]
    API --> R[(Redis)]
```

PostgreSQL and Redis run in Docker Compose; the API runs on the host during development.

The backend is packaged by feature (`auth`, `event`, `seat`, `booking`, `payment`,
`notification`, `waitingroom`, `common`), and each feature is layered controller -> service -> repository.

## Booking flow

```mermaid
sequenceDiagram
    participant C as Client
    participant API as Spring Boot API
    participant R as Redis
    participant DB as PostgreSQL
    participant PSP as Payment provider (mock)

    C->>API: POST /seats/{id}/hold
    API->>DB: seat exists and not BOOKED?
    API->>R: SET seat:{event}:{seat} {user} NX EX 600
    R-->>API: OK (first) or nil (taken)
    API-->>C: 200 expiresAt, or 409

    C->>API: POST /bookings + Idempotency-Key
    API->>DB: claim key (INSERT ... ON CONFLICT DO NOTHING)
    Note over API,DB: key already used? replay the stored answer (or 409 in progress, 422 if request differs)
    API->>R: MGET holds: all still mine?
    API->>DB: price the seats (server side)
    API->>PSP: charge(amount, same key)
    Note over API,PSP: no DB transaction is open during this call
    PSP-->>API: SUCCEEDED / DECLINED / timeout (outcome unknown)
    API->>DB: BEGIN
    API->>DB: UPDATE seats SET status=BOOKED WHERE id=? AND version=?
    API->>DB: INSERT booking (payment_id), booking_seats (UNIQUE event_id+seat_id)
    API->>DB: COMMIT
    Note over API,DB: Lost race = 0 rows updated or unique violation: rollback, then refund the payment
    API->>R: release my holds (Lua compare-and-delete)
    API->>DB: store final answer under the key
    API-->>C: 201 booking
```

Redis decides who may *try* to book; PostgreSQL decides who *did*. A wrong or empty Redis can cause an
unfair ordering at worst, never a double booking.

## Notifications: transactional outbox -> Redis Streams

```mermaid
flowchart LR
    B[Booking transaction] -->|same transaction| O[(outbox table)]
    O -->|poll, FOR UPDATE SKIP LOCKED| P[Outbox publisher]
    P -->|XADD| S[(stream:booking-events)]
    S -->|XREADGROUP, group notifications| C[Notification consumer]
    C -->|dedupe key per outbox id| N[Log notification]
    C -.->|after max deliveries| D[(stream:booking-events:dlq)]
```

The booking row and its `BOOKING_CONFIRMED` outbox row commit together or not at all, so an event can
never be lost (booking saved, event not) or invented (event sent, booking rolled back). A scheduled
publisher moves unpublished rows to a Redis Stream and marks them published. A consumer group reads
the stream and sends the notification (a log line for now), acknowledging a message only after it has
been handled. Delivery is at-least-once, so the consumer ignores an outbox id it has already sent.
A message that keeps failing is moved to a dead-letter stream instead of blocking the rest.

## Live seat map (WebSocket / STOMP)

```mermaid
sequenceDiagram
    participant W as Browser
    participant API as Spring Boot API
    W->>API: connect ws://host/ws (no login needed)
    W->>API: SUBSCRIBE /topic/events/{id}/seats
    Note over W,API: any other destination, or any client SEND, closes the connection
    API-->>W: {seatId, status: HELD, expiresAt} on hold
    API-->>W: {seatId, status: AVAILABLE} on release
    API-->>W: {seatId, status: BOOKED} after a booking commits
```

The seat map is public data and read-only for clients. Only the server publishes, and only after the
action has actually happened (bookings are broadcast after commit). Broadcasting is best effort: a
failure is logged and never fails a hold or a booking. A hold that simply expires is not broadcast;
clients use the `expiresAt` from the HELD message to free the seat on their own clock.

## Waiting room and rate limiting

```mermaid
flowchart LR
    U[User request] --> RL{Token bucket<br/>per user}
    RL -->|empty| X[429 + Retry-After]
    RL -->|token| J[Join waiting room]
    J --> Q[(Sorted set<br/>by arrival number)]
    T[Scheduler] -->|at most N per interval| Q
    Q --> P[(Admission pass<br/>with TTL)]
    P --> H{Hold request:<br/>pass present?}
    H -->|no| F[403]
    H -->|yes| S[Seat hold, then booking]
```

The rate limiter runs before every authenticated `/api` request. The waiting room is optional; when it is on,
only seat holds require a pass, because a booking already requires holds. Both do their check-and-update inside
a Redis Lua script, so parallel requests and several API instances see one consistent state.

## Web app

React, TypeScript, Vite and Tailwind. In development the Vite server forwards `/api` and `/ws` to the backend, so
the browser sees a single origin. The logic that matters is kept out of the components in `src/lib`, where it is
unit tested: merging seat snapshots with live updates, and deciding when an `Idempotency-Key` may be thrown away.

## Observability and load testing

```mermaid
flowchart LR
    API[Spring Boot API] -->|/actuator/prometheus| P[Prometheus]
    P --> G[Grafana dashboard]
    K[k6 load test] --> API
    V[verify.sql] --> PG[(PostgreSQL)]
```

Micrometer exposes standard metrics (requests, latency, JVM, connection pool, web threads) and business ones:
holds, bookings, payments, notifications, rate limiting, queue size and outbox backlog. The load test is judged by
the database afterwards, not only by HTTP responses. Results are in [benchmarks.md](benchmarks.md).

## Delivery

```mermaid
flowchart LR
    PUSH[Push or pull request] --> B[Backend tests]
    PUSH --> F[Frontend check, tests, build]
    PUSH --> L[Small load test plus database checks]
```

Three independent GitHub Actions jobs, defined in `.github/workflows/ci.yml`. They run the same commands as a
developer does locally. Failure logs and test reports are kept as workflow artifacts.

