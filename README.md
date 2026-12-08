# TicketRush

A high-concurrency ticket booking platform. Design goal: **zero double bookings under heavy
concurrent load, with idempotent payments.**

> Work in progress. Done so far: project setup, JWT authentication, event and seat APIs, Redis seat holds, race-safe booking, and idempotent mock payments.

## Stack

Java 21, Spring Boot 4.1, PostgreSQL 18, Redis 8, Flyway, JUnit 5 and Testcontainers.

## Run locally

Prerequisites: JDK 21 and Docker Desktop. Edit `.env` after copying it and set `POSTGRES_PASSWORD`.

```bash
cp .env.example .env
docker compose --env-file .env -f infra/docker-compose.yml up -d --wait
cd backend
./mvnw spring-boot:run
```

In a second terminal:

```bash
curl http://localhost:8080/actuator/health
```

## Try the API

With the app running (set `SEED_ENABLED=true` in `.env` to load three demo events):

```bash
curl -X POST localhost:8080/api/auth/register -H 'Content-Type: application/json' -d '{"email":"me@example.com","password":"correct-horse-battery","fullName":"Me"}'
curl -X POST localhost:8080/api/auth/login -H 'Content-Type: application/json' -d '{"email":"me@example.com","password":"correct-horse-battery"}'
curl localhost:8080/api/events
curl localhost:8080/api/events/1/seats
curl localhost:8080/api/auth/me -H 'Authorization: Bearer PASTE_TOKEN_HERE'
```

Book a seat (use the token from login, and ids from the events and seats calls):

```bash
curl -X POST localhost:8080/api/events/1/seats/5/hold -H 'Authorization: Bearer PASTE_TOKEN_HERE'
curl -X POST localhost:8080/api/bookings -H 'Authorization: Bearer PASTE_TOKEN_HERE' -H 'Idempotency-Key: PASTE_A_NEW_UUID' -H 'Content-Type: application/json' -d '{"eventId":1,"seatIds":[5],"paymentMethod":"tok_success"}'
```

Booking charges the (mock) payment provider and **needs an `Idempotency-Key` header**: generate a new UUID per
purchase and reuse it for every retry of that purchase. Sending the same key again returns the original result
(header `Idempotent-Replayed: true`) and never charges twice.

| `paymentMethod` | Mock provider behaviour |
|---|---|
| `tok_success` (or omitted, by default) | Charge succeeds |
| `tok_decline` | Card declined: `402` |
| `tok_timeout` | Charge goes through but the response is lost: `504`; retry with the same key |

| Booking response | Meaning |
|---|---|
| `201` | Booked and paid |
| `402` | Payment declined (final) |
| `409` | Seats lost: no hold, or taken while paying (then refunded), or the same key is still in progress |
| `422` | The same `Idempotency-Key` was reused for a different request |
| `504` | Payment provider timed out, outcome unknown: retry with the same key |

| Endpoint | Auth | Purpose |
|---|---|---|
| `POST /api/auth/register` | public | Create an account |
| `POST /api/auth/login` | public | Returns a JWT access token |
| `GET /api/auth/me` | token | Current user |
| `GET /api/events` | public | List events |
| `GET /api/events/{id}` | public | Event details |
| `GET /api/events/{id}/seats` | public | Seat map: `AVAILABLE`, `HELD` or `BOOKED` |
| `POST /api/events/{id}/seats/{seatId}/hold` | token | Hold a seat for 10 minutes |
| `DELETE /api/events/{id}/seats/{seatId}/hold` | token | Release your hold |
| `POST /api/bookings` | token + `Idempotency-Key` | Pay for and confirm a booking for seats you hold (max 6) |
| `GET /api/bookings` | token | Your bookings |
| `POST /api/events/{id}/waiting-room` | token | Join the queue (when the waiting room is on) |
| `GET /api/events/{id}/waiting-room` | token | Your place: `WAITING`, `ADMITTED`, `NOT_JOINED` or `NOT_REQUIRED` |
| `WS /ws` | public, read-only | STOMP: subscribe to `/topic/events/{id}/seats` |

## Live seat map and notifications

Watch seat changes as they happen (needs Node 22+; no login needed). Run it from the project root, the folder that contains `docs/`:

```bash
node docs/examples/watch-seats.mjs 1
```

Hold and book a seat from another terminal and the watcher prints `HELD`, then `BOOKED`. A browser connects to
`ws://localhost:8080/ws` with STOMP and subscribes to `/topic/events/{id}/seats`; the connection is read-only.

Each confirmed booking also writes an outbox row in the same database transaction. A background worker moves it
to a Redis Stream and a consumer group logs a notification, so the app log shows a line like
`NOTIFICATION to=m***@example.com subject="Booking #5 confirmed" ...`. Set `MESSAGING_ENABLED=false` to turn the
workers off.

## Waiting room and rate limiting

**Rate limit** (on by default): each logged-in user may burst 20 requests, then 10 per second. Beyond that the
API answers `429` with a `Retry-After` header. Tune it with `RATE_LIMIT_CAPACITY` and
`RATE_LIMIT_REFILL_PER_SECOND`.

**Waiting room** (off by default): start the API with it on, admitting one user every 3 seconds so you can watch:

```bash
cd backend
WAITING_ROOM_ENABLED=true WAITING_ROOM_ADMIT_BATCH=1 WAITING_ROOM_ADMIT_INTERVAL_MS=3000 ./mvnw spring-boot:run
```

Holding a seat now answers `403` until you have been admitted. Join, then check your place until it says
`ADMITTED`:

```bash
curl -X POST localhost:8080/api/events/1/waiting-room -H 'Authorization: Bearer PASTE_TOKEN_HERE'
curl localhost:8080/api/events/1/waiting-room -H 'Authorization: Bearer PASTE_TOKEN_HERE'
```

Every error uses one JSON shape: `timestamp`, `status`, `error`, `message`, `path`, `fieldErrors`.

## Run the web app

With the backend running, in another terminal (needs Node 22.12+; `npm install` is only needed the first time):

```bash
cd frontend
npm install
npm run dev
```

Open http://localhost:5173 (use `localhost`, not `127.0.0.1`: the live seat map only accepts that origin). Create an
account, pick an event, click seats to hold them and pay. The "Test card" menu lets you try a decline or a provider
timeout. Open a second browser window to watch seats change live.

## Monitoring

Prometheus and Grafana are optional. With the backend running:

```bash
docker compose --env-file .env -f infra/docker-compose.yml --profile monitoring up -d --build
```

Open the dashboard at http://localhost:3000 (no login) and Prometheus at http://localhost:9090. Use `--build`
again after editing anything under `infra/`, because the settings are copied into the images. No container mounts a
folder from your machine.

## Load test

With the backend running, from the project root (needs Docker and Node):

```bash
./loadtest/run.sh
```

It creates 5000 test users (takes a minute), a new 500-seat event, runs k6, then checks the database and fails if
anything is inconsistent. For a quick run: `USERS=100 VUS=50 ./loadtest/run.sh`. Results from this project are in
[docs/benchmarks.md](docs/benchmarks.md). The test leaves its events and users in your database.

## Test

Docker must be running for the backend tests.

```bash
cd backend
./mvnw verify
```

Frontend type check, tests and build (no Docker or backend needed):

```bash
cd frontend
npm test
npm run build
```

## Stop

The first command keeps your data; the second (`-v`) deletes it.

```bash
docker compose --env-file .env -f infra/docker-compose.yml down
docker compose --env-file .env -f infra/docker-compose.yml down -v
```

## Layout

| Folder | Contents |
|---|---|
| `backend/` | Spring Boot API, packaged by feature |
| `frontend/` | React + TypeScript web app |
| `loadtest/` | k6 load test and database consistency checks |
| `infra/` | Docker Compose and monitoring config |
| `docs/` | [Architecture](docs/architecture.md) and [design decisions](docs/design-decisions.md), [benchmarks](docs/benchmarks.md) |
