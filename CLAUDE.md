# TicketRush: project rules

High-concurrency ticket booking platform. Portfolio project.
**Core goal: zero double bookings under heavy concurrent load, with idempotent payments.**

## Working agreement
- Do ONE phase at a time, then stop, summarise the changes and explain how to run them.
- Explain key decisions.
- Do not run git commands that change anything. Give copy-paste commands; the owner runs them.
- The same applies to installing tools: give commands, don't install.

## Hard constraints
- 100% free: no paid services, no AWS. Everything runs locally with Docker Compose.
- Backend: Java 21, Spring Boot 4.1.x, Maven (wrapper). Chosen over 3.x because 3.x no longer gets free patches.
- Frontend: React + TypeScript + Vite + Tailwind.
- PostgreSQL. Redis for cache, locks and queues (Redis Streams for messaging, no Kafka).
- Flyway migrations. Spring Security + JWT.
- JUnit 5 + Testcontainers. k6 load tests.
- Actuator + Micrometer + Prometheus + Grafana. GitHub Actions CI.

## Layout
- `backend/`: Spring Boot, package-by-feature: `auth`, `event`, `seat`, `booking`, `payment`, `notification`, `waitingroom`, `common`
- `frontend/`: React app
- `loadtest/`: k6 scripts
- `infra/`: docker-compose.yml, prometheus.yml, Grafana dashboards
- `docs/`: architecture.md, design-decisions.md

## Core design (implement exactly)
1. Seat hold: Redis `SET seat:{eventId}:{seatId} {userId} NX EX 600`. Holds expire automatically.
2. Booking confirmation: PostgreSQL transaction with optimistic locking (`@Version` on Seat)
   AND a unique constraint on `booking_seats(event_id, seat_id)` as the final safety net.
3. Payments: mock service (configurable success/failure/timeout). Client sends an `Idempotency-Key`
   header; store key + response; retries return the stored response.
4. Transactional outbox: booking + outbox row in one transaction; a scheduled worker publishes to
   Redis Streams; a consumer group sends notifications (logged).
5. Waiting room: Redis sorted-set queue admitting users at a configurable rate under high traffic.
6. Per-user rate limiting with a Redis token bucket.
7. Live seat map: WebSocket (STOMP) broadcasts seat status changes.

## Tables
`users`, `events`, `seats` (with version), `bookings`, `booking_seats` (unique event_id+seat_id),
`payments` (unique idempotency_key), `idempotency_records`, `outbox`.
Each table is added by a migration in the phase that first uses it.

## Correctness notes (do not forget)
- A hold can expire during payment: the DB constraint stops the double booking, and a user who
  paid but lost the seat needs a refund path.
- Releasing a hold must check ownership atomically (Lua compare-and-delete).
- Cancelling a booking must delete or archive its `booking_seats` rows so the seat can be resold.

## Code rules
- controller -> service -> repository. DTOs only in API responses, never entities.
- Global exception handler with one consistent error JSON shape.
- Jakarta Bean Validation on inputs.
- Meaningful logs. No secrets in code: environment variables, documented in `.env.example`.
- Never edit an applied Flyway migration; add a new one.
- Tests for every service, including 100+ parallel booking requests for one seat asserting
  exactly one succeeds.
- Keep it simple; nothing beyond the design above.

## Phases
1. Repo setup: CLAUDE.md, docker-compose, Spring Boot skeleton, Flyway, health check.
2. Auth (register/login, JWT) + Event and Seat APIs + seed data.
3. Seat holds + booking flow with optimistic locking + concurrency tests.
4. Mock payments + idempotency keys + failure/timeout handling.
5. Outbox + Redis Streams worker + notifications + WebSocket live seat map.
6. Waiting room + rate limiting.
7. Frontend: event list, live seat map, hold timer, checkout, my bookings.
8. Observability + k6 load tests (e.g. 5000 users, 500 seats) + SQL check for double bookings.
9. GitHub Actions CI, README (Mermaid diagram, setup, benchmarks), design-decisions.md.

## Status
All nine phases are complete. Further work should be small, tested and follow the rules above.

## Commands
- Start services: `docker compose --env-file .env -f infra/docker-compose.yml up -d --wait`
- Run backend: `cd backend && ./mvnw spring-boot:run`
- Test (needs Docker running): `cd backend && ./mvnw verify`
- Health: `curl http://localhost:8080/actuator/health`
- Run frontend: `cd frontend && npm run dev` (http://localhost:5173)
- Test frontend: `cd frontend && npm test && npm run build`
- Monitoring: `docker compose --env-file .env -f infra/docker-compose.yml --profile monitoring up -d --build`
- Load test (API running): `./loadtest/run.sh`
- CI: `.github/workflows/ci.yml` runs backend tests, frontend check/tests/build and a small load test on every push.
- No bind mounts of host folders into containers: Docker Desktop has no access to them.
