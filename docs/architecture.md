# Architecture

## Current

```mermaid
flowchart LR
    API[Spring Boot API] --> PG[(PostgreSQL)]
    API --> R[(Redis)]
```

PostgreSQL and Redis run in Docker Compose; the API runs on the host during development.

The backend is packaged by feature (`auth`, `event`, `seat`, `booking`, `payment`,
`notification`, `common`), and each feature is layered controller -> service -> repository.

## Planned

- Redis seat holds with a 10-minute expiry
- Booking transaction with optimistic locking and a unique-constraint safety net
- Mock payments with idempotency keys
- Transactional outbox published to Redis Streams
- Waiting room and per-user rate limiting
- Live seat map over WebSocket (STOMP)
