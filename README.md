# TicketRush

A high-concurrency ticket booking platform. Design goal: **zero double bookings under heavy
concurrent load, with idempotent payments.**

> Work in progress. Done so far: project setup, database migrations and health check.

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
