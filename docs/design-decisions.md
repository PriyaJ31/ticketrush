# Design decisions

## Spring Boot 4.1 rather than 3.x
Free security patches for the 3.x line ended in June 2026; 4.1 receives them until July 2027.
Trade-off: many online examples still target 3.x, and several starter and package names changed.

## Flyway owns the schema
Hibernate runs with `ddl-auto: validate`, so schema changes are explicit, versioned SQL and any
mismatch with the entities fails at startup.

## Tables are introduced with their features
Each migration arrives with the code that uses it, instead of guessing the whole schema up front.

## Integration tests use real PostgreSQL and Redis
Locking and constraint behaviour is the core of this project, and in-memory substitutes such as
H2 do not reproduce it faithfully. Trade-off: tests need Docker.

## Only infrastructure runs in Docker during development
The API runs on the host for faster restarts and easier debugging.

## JWT with Spring Security's built-in support (HS256)
No third-party JWT library: Spring's resource-server support signs and verifies tokens with Nimbus,
which is already on the classpath. The API is stateless, so any instance can verify a token without
a session store. Trade-offs: a symmetric secret means every service that verifies tokens could also
forge them (fine for one backend; use asymmetric keys if it were split up), and a token cannot be
revoked before it expires, so the lifetime is short and configurable. There is no refresh token yet.

## Login does not reveal which emails exist
Unknown email and wrong password return the same message, and an unknown email still runs a BCrypt
comparison so the response time does not give it away.

## The database decides duplicate registrations
An "email exists" check alone is racy, so the unique constraint is the real guard and its violation
is mapped to HTTP 409. A test fires 20 parallel registrations and expects exactly one to succeed.

## Seat status: AVAILABLE or BOOKED in Postgres, HELD only in Redis
Holds are temporary and expire on their own, so they never touch the database. The seats table
carries a `version` column for optimistic locking when bookings are confirmed.

## One error format, written in two places
Controllers' exceptions go through a `@RestControllerAdvice`; Spring Security rejects requests in a
filter before controllers run, so a small writer produces the identical JSON for 401 and 403.

## Demo data is opt-in
Seeding runs only when `SEED_ENABLED=true` and the events table is empty.
