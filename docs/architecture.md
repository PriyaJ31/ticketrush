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

## Planned

- Transactional outbox published to Redis Streams
- Waiting room and per-user rate limiting
- Live seat map over WebSocket (STOMP)
