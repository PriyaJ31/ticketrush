# TicketRush

[![CI](https://github.com/PriyaJ31/ticketrush/actions/workflows/ci.yml/badge.svg)](https://github.com/PriyaJ31/ticketrush/actions/workflows/ci.yml)

A ticket-booking platform built around one promise: **no seat is ever sold twice, and no customer is ever charged
twice, even when thousands of people click at the same moment.** It runs entirely on a laptop with free tools.

It was load-tested with **5000 users competing for 500 seats: exactly 500 were sold, with zero double bookings**,
and a harsher run in which holds expire during payment ended with every late payer refunded
(see [results](#results)).

## How it works

```mermaid
flowchart LR
    WEB["React web app"] -->|"REST /api"| API
    WEB <-->|"STOMP /ws, live seat map"| API
    API["Spring Boot API"] --> PG[("PostgreSQL: source of truth")]
    API --> R[("Redis: holds, queue, rate limits, streams")]
    API -.->|"/actuator/prometheus"| PROM[Prometheus] --> GRAF[Grafana]
```

Two layers protect every seat. **Redis** hands out a ten-minute hold to the first user who asks, which keeps things
fair and fast. **PostgreSQL** is the only place a seat becomes sold, and it enforces that with optimistic locking
and a unique constraint, so even a wrong or empty Redis cannot cause a double booking.

```mermaid
sequenceDiagram
    participant C as Client
    participant API as API
    participant R as Redis
    participant DB as PostgreSQL
    participant PSP as Payment provider (mock)

    C->>API: hold seat
    API->>R: SET seat key NX EX 600
    R-->>API: OK for the first caller only
    C->>API: book + Idempotency-Key
    API->>DB: claim the key (a retry gets the stored answer)
    API->>R: do I still hold every seat?
    API->>PSP: charge (no DB transaction open)
    API->>DB: one transaction: seats BOOKED, booking, outbox event
    Note over API,DB: Lost the race? The transaction rolls back and the payment is refunded
    API-->>C: 201 booking
```

More diagrams and the reasoning are in [docs/architecture.md](docs/architecture.md) and
[docs/design-decisions.md](docs/design-decisions.md).

## Screenshots

The live seat map. Grey seats are free, orange are held by someone else, dark ones are sold, and green are yours.
Choosing seats starts a 10-minute countdown. The page updates by itself as other people act.

![Seat map with three seats chosen and the checkout panel](docs/screenshots/seat-map.png)

If a payment times out, the page does not guess. It says the outcome is unknown and offers a retry that reuses the
same idempotency key, so the customer cannot be charged twice.

![Checkout after a payment timeout, offering a safe retry](docs/screenshots/payment-retry.png)

When demand is high, the waiting room lets people in at a fixed rate and shows their place in line.

![Waiting room showing the queue position](docs/screenshots/waiting-room.png)

The Grafana dashboard during the 5000-user load test (12 panels, provisioned from files).

![Grafana dashboard recorded during the load test](docs/screenshots/grafana.png)

<details>
<summary>More: event list and My bookings</summary>

![Event list](docs/screenshots/events.png)

![My bookings](docs/screenshots/my-bookings.png)

</details>

## What it guarantees, and how that is checked

| Guarantee | How | Evidence |
|---|---|---|
| A seat is sold at most once | Redis hold, `@Version` optimistic lock and `UNIQUE (event_id, seat_id)` | 100+ parallel bookings of one seat: exactly one wins. Removing the safeguards makes these tests fail. Ten consistency queries after each load test |
| A retry never charges twice | `Idempotency-Key` with the answer stored, plus unique constraints on payments and bookings | Replay, timeout and lost-response tests; replays inside the load test |
| Paid but lost the seat? Refunded | The database decides, then the payment is refunded | 144 automatic refunds in the load test with expiring holds |
| A booking and its notification never disagree | Transactional outbox, Redis Streams, deduplicating consumer | Tests for crashes, duplicates and poison messages |
| A traffic spike does not take the system down | Per-user token-bucket rate limit and an optional waiting room | Exact-count tests under 100 parallel callers |

## Results

Single runs on one laptop that also ran the database, Redis and the load generator. Full details and caveats are in
[docs/benchmarks.md](docs/benchmarks.md).

| 5000 users at once, 500 seats | |
|---|---|
| Seats sold / seats sold twice | 500 / **0** |
| Unexpected responses | 0 of 30,319 requests |
| Throughput | about 1180 requests per second |
| Latency (median / 95th percentile) | 3.3 s / 5.0 s, with the machine's CPU at 100% |
| Paid-then-refused users in the expiring-holds run | 144, all refunded |

The latency is high because everything shared one machine; it is not a capacity figure for the application.

## Tech stack

| Area | Tools |
|---|---|
| Backend | Java 21, Spring Boot 4.1, Spring Security with JWT, JPA, Flyway |
| Data | PostgreSQL 18, Redis 8 (holds, queue, rate limits, Streams) |
| Live updates | STOMP over WebSocket |
| Web app | React, TypeScript, Vite, Tailwind CSS |
| Tests | JUnit 5, Testcontainers, Vitest, k6 |
| Operations | Docker Compose, Micrometer, Prometheus, Grafana, GitHub Actions |

Everything is free to run and nothing needs a cloud account.

## Quick start

You need JDK 21, Docker Desktop and Node 22.12 or newer.

```bash
cp .env.example .env
```

Open `.env` and set `POSTGRES_PASSWORD` and `JWT_SECRET` (for example with the output of `openssl rand -hex 32`).
Then start the database and Redis, and the API:

```bash
docker compose --env-file .env -f infra/docker-compose.yml up -d --wait
cd backend
./mvnw spring-boot:run
```

In a second terminal, start the web app:

```bash
cd frontend
npm install
npm run dev
```

Open http://localhost:5173 (use `localhost`, not `127.0.0.1`: the live seat map only accepts that origin), create an
account and book a seat. The "Test card" menu lets you try a decline or a payment timeout, and a second browser
window shows seats changing live. API examples are in [docs/api.md](docs/api.md).

### Optional extras

Monitoring, with a dashboard at http://localhost:3000 (no login):

```bash
docker compose --env-file .env -f infra/docker-compose.yml --profile monitoring up -d --build
```

The load test (needs the API running; creates 5000 users, a new event, runs k6, then checks the database):

```bash
./loadtest/run.sh
```

It leaves its events and users in your database. For a quick run use `USERS=100 VUS=50 ./loadtest/run.sh`.

### Stop

The first command keeps your data; the second (`-v`) deletes it.

```bash
docker compose --env-file .env -f infra/docker-compose.yml --profile monitoring down
docker compose --env-file .env -f infra/docker-compose.yml --profile monitoring down -v
```

## Tests and CI

```bash
cd backend && ./mvnw verify
cd frontend && npm test && npm run build
```

The backend tests need Docker: they start real PostgreSQL and Redis containers, because locking and constraint
behaviour is the point of the project. There are 140 backend and 27 frontend tests.

On every push and pull request, [GitHub Actions](.github/workflows/ci.yml) runs the backend tests, the frontend type
check, tests and build, and a small load test (300 users) that fails if the database is left inconsistent.

## Project layout

| Folder | Contents |
|---|---|
| `backend/` | Spring Boot API, one package per feature (`auth`, `event`, `seat`, `booking`, `payment`, `notification`, `waitingroom`, `common`) |
| `frontend/` | React and TypeScript web app |
| `loadtest/` | k6 scenario, user setup and the database consistency checks |
| `infra/` | Docker Compose, Prometheus and Grafana configuration |
| `docs/` | [Architecture](docs/architecture.md), [design decisions](docs/design-decisions.md), [API](docs/api.md), [benchmarks](docs/benchmarks.md) |

## Known limits and next steps

- Payments are a mock. A failed refund is only recorded for manual follow-up; a reconciliation job would retry it.
- The live seat map uses an in-memory broker, so it works for a single API instance only.
- No cancellation flow yet, and old outbox and idempotency rows are never cleaned up.
- Logins are not rate limited, and the access token lives in the browser's `sessionStorage`.
- There is no deployment setup; the project is built to run locally.

The full list, with the reasoning behind each choice, is in [docs/design-decisions.md](docs/design-decisions.md).

## License

Released under the [MIT License](LICENSE).
