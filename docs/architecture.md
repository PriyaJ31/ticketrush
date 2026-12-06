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

## Booking flow

```mermaid
sequenceDiagram
    participant C as Client
    participant API as Spring Boot API
    participant R as Redis
    participant DB as PostgreSQL

    C->>API: POST /seats/{id}/hold
    API->>DB: seat exists and not BOOKED?
    API->>R: SET seat:{event}:{seat} {user} NX EX 600
    R-->>API: OK (first) or nil (taken)
    API-->>C: 200 expiresAt, or 409

    C->>API: POST /bookings (seat ids)
    API->>R: MGET holds: all still mine?
    R-->>API: holders
    API->>DB: BEGIN
    API->>DB: UPDATE seats SET status=BOOKED WHERE id=? AND version=?
    API->>DB: INSERT booking, booking_seats (UNIQUE event_id+seat_id)
    API->>DB: COMMIT
    Note over API,DB: Lost race = 0 rows updated or unique violation, so rollback and 409
    API->>R: release my holds (Lua compare-and-delete)
    API-->>C: 201 booking
```

Redis decides who may *try* to book; PostgreSQL decides who *did*. A wrong or empty Redis can cause an
unfair ordering at worst, never a double booking.

## Planned

- Mock payments with idempotency keys
- Transactional outbox published to Redis Streams
- Waiting room and per-user rate limiting
- Live seat map over WebSocket (STOMP)
