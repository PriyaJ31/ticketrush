# TicketRush

A high-concurrency ticket booking platform. Design goal: **zero double bookings under heavy
concurrent load, with idempotent payments.**

> Work in progress. Done so far: project setup, JWT authentication, event and seat APIs, Redis seat holds, and race-safe booking.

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
curl -X POST localhost:8080/api/bookings -H 'Authorization: Bearer PASTE_TOKEN_HERE' -H 'Content-Type: application/json' -d '{"eventId":1,"seatIds":[5]}'
```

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
| `POST /api/bookings` | token | Confirm a booking for seats you hold (max 6) |
| `GET /api/bookings` | token | Your bookings |

Every error uses one JSON shape: `timestamp`, `status`, `error`, `message`, `path`, `fieldErrors`.

## Test

Docker must be running.

```bash
cd backend
./mvnw verify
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
| `frontend/` | React app (planned) |
| `loadtest/` | k6 load tests (planned) |
| `infra/` | Docker Compose and monitoring config |
| `docs/` | [Architecture](docs/architecture.md) and [design decisions](docs/design-decisions.md) |
