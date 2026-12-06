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

## Two layers: Redis holds for fairness, PostgreSQL for correctness
A hold is a Redis key set with `SET ... NX EX 600`: one atomic command, first caller wins, and it
expires by itself, so abandoned carts need no cleanup job and never load the database. Redis is not
trusted for correctness, though: it can be flushed, restarted, or a hold can expire during checkout.
So every booking is re-checked by the database, which is the only place a seat becomes sold.

## Optimistic locking (and a unique constraint) instead of pessimistic locks
`@Version` on `Seat` makes the booking UPDATE carry `WHERE version = ?`, so the loser of a race
updates zero rows and its transaction rolls back. No locks are held while a request thinks or waits,
so thousands of users can read and hold without blocking each other. Pessimistic `SELECT ... FOR
UPDATE` would serialise every contender on the hot seat and hold a database connection while waiting.
The cost: losers get an error instead of queueing, which is the right behaviour for a sold seat, and
a retry is pointless because the seat is gone. The unique constraint on `booking_seats(event_id,
seat_id)` is a second, independent net: it holds even if the application code or the version check is
wrong. Tests prove it by removing both nets and watching the concurrency tests fail.

## Why Redis for holds, not database row locks
A hold lasts minutes. Holding a database lock or connection that long would exhaust the pool and
block unrelated work. Redis holds cost one key each and TTL expiry is built in.

## Booking is all-or-nothing across seats
Seats, the booking row and the booking_seats rows commit in one transaction, so a booking can never
be half-made. A test races overlapping seat pairs and checks that no pair is ever split.

## Releasing a hold never deletes someone else's
Release is a Lua script (`GET`, compare, `DEL`) that Redis runs as one step. A plain GET then DEL could
delete a hold that another user acquired in between.

## The database transaction is kept short and outside Redis calls
Hold checks and releases happen before and after the transaction, so a slow Redis call never keeps a
database connection busy. After commit, a failed release is only logged: the hold expires anyway and
a paid booking must not turn into an error.

## Known limitations (deliberate for now)
- A user can hold many seats and block them for ten minutes. A per-user cap or the rate limiter
  (Phase 6) addresses this.
- No payment yet: confirming a booking is a single step. Phase 4 puts payment between the hold check
  and the commit, and a hold that expires during payment will need a refund path.
- No cancellation. When added, it must delete or archive the `booking_seats` rows so the seat can be
  sold again.
- Seat-map changes are not pushed to browsers until the WebSocket work in Phase 5.
