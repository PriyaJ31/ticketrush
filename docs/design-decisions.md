# Design decisions

Why the system is built the way it is, grouped by topic. Each entry says what was chosen, why, and what it costs.
The recurring theme is the project's core promise: no seat sold twice and no customer charged twice.

## Contents

- [Foundations](#foundations)
- [Authentication](#authentication)
- [Seats and booking: the core guarantee](#seats-and-booking-the-core-guarantee)
- [Payments and idempotency](#payments-and-idempotency)
- [Notifications: outbox and Redis Streams](#notifications-outbox-and-redis-streams)
- [Live seat map](#live-seat-map)
- [Traffic protection](#traffic-protection)
- [Web app](#web-app)
- [Observability and load testing](#observability-and-load-testing)
- [Delivery](#delivery)
- [Known limitations](#known-limitations)

## Foundations

### Spring Boot 4.1 rather than 3.x

Free security patches for the 3.x line ended in June 2026; 4.1 receives them until July 2027.
Trade-off: many online examples still target 3.x, and several starter and package names changed.

### Flyway owns the schema

Hibernate runs with `ddl-auto: validate`, so schema changes are explicit, versioned SQL and any
mismatch with the entities fails at startup.

### Tables are introduced with their features

Each migration arrives with the code that uses it, instead of guessing the whole schema up front.

### Integration tests use real PostgreSQL and Redis

Locking and constraint behaviour is the core of this project, and in-memory substitutes such as
H2 do not reproduce it faithfully. Trade-off: tests need Docker.

### Only infrastructure runs in Docker during development

The API runs on the host for faster restarts and easier debugging.

### Demo data is opt-in

Seeding runs only when `SEED_ENABLED=true` and the events table is empty.

### One error format, written in two places

Controllers' exceptions go through a `@RestControllerAdvice`; Spring Security rejects requests in a
filter before controllers run, so a small writer produces the identical JSON for 401 and 403.

## Authentication

### JWT with Spring Security's built-in support (HS256)

No third-party JWT library: Spring's resource-server support signs and verifies tokens with Nimbus,
which is already on the classpath. The API is stateless, so any instance can verify a token without
a session store. Trade-offs: a symmetric secret means every service that verifies tokens could also
forge them (fine for one backend; use asymmetric keys if it were split up), and a token cannot be
revoked before it expires, so the lifetime is short and configurable. There is no refresh token yet.

### Login does not reveal which emails exist

Unknown email and wrong password return the same message, and an unknown email still runs a BCrypt
comparison so the response time does not give it away.

### The database decides duplicate registrations

An "email exists" check alone is racy, so the unique constraint is the real guard and its violation
is mapped to HTTP 409. A test fires 20 parallel registrations and expects exactly one to succeed.

## Seats and booking: the core guarantee

### Seat status: AVAILABLE or BOOKED in Postgres, HELD only in Redis

Holds are temporary and expire on their own, so they never touch the database. The seats table
carries a `version` column for optimistic locking when bookings are confirmed.

### Two layers: Redis holds for fairness, PostgreSQL for correctness

A hold is a Redis key set with `SET ... NX EX 600`: one atomic command, first caller wins, and it
expires by itself, so abandoned carts need no cleanup job and never load the database. Redis is not
trusted for correctness, though: it can be flushed, restarted, or a hold can expire during checkout.
So every booking is re-checked by the database, which is the only place a seat becomes sold.

### Optimistic locking (and a unique constraint) instead of pessimistic locks

`@Version` on `Seat` makes the booking UPDATE carry `WHERE version = ?`, so the loser of a race
updates zero rows and its transaction rolls back. No locks are held while a request thinks or waits,
so thousands of users can read and hold without blocking each other. Pessimistic `SELECT ... FOR
UPDATE` would serialise every contender on the hot seat and hold a database connection while waiting.
The cost: losers get an error instead of queueing, which is the right behaviour for a sold seat, and
a retry is pointless because the seat is gone. The unique constraint on `booking_seats(event_id,
seat_id)` is a second, independent net: it holds even if the application code or the version check is
wrong. Tests prove it by removing both nets and watching the concurrency tests fail.

### Why Redis for holds, not database row locks

A hold lasts minutes. Holding a database lock or connection that long would exhaust the pool and
block unrelated work. Redis holds cost one key each and TTL expiry is built in.

### Booking is all-or-nothing across seats

Seats, the booking row and the booking_seats rows commit in one transaction, so a booking can never
be half-made. A test races overlapping seat pairs and checks that no pair is ever split.

### Releasing a hold never deletes someone else's

Release is a Lua script (`GET`, compare, `DEL`) that Redis runs as one step. A plain GET then DEL could
delete a hold that another user acquired in between.

### The database transaction is kept short and outside Redis calls

Hold checks and releases happen before and after the transaction, so a slow Redis call never keeps a
database connection busy. After commit, a failed release is only logged: the hold expires anyway and
a paid booking must not turn into an error.

## Payments and idempotency

### Idempotency keys make retries safe

Networks fail after the work is done, so clients must be able to retry. `POST /api/bookings` requires an
`Idempotency-Key`. The first request claims the key with `INSERT ... ON CONFLICT DO NOTHING` (the unique
constraint picks exactly one winner among concurrent requests), runs, and stores its final answer. Repeats get
that stored answer back without re-running anything. Keys are scoped per user, so one user can neither collide
with nor read another's. The same key with a different request body is rejected (422), because silently
returning an old answer for a different request would hide a client bug.

### Only final answers are stored

Success, a decline, and "seat lost, refunded" will never change, so they are stored and replayed. Validation
errors, timeouts and crashes are not final: the key is released so a retry gets a fresh attempt. A request stuck
`IN_PROGRESS` past a timeout is assumed to have crashed and is taken over with a compare-and-swap update, so
one caller wins it.

### A payment timeout means "unknown", never "failed"

When the provider does not answer, money may have moved. We save the payment as `TIMED_OUT`, keep the seats held,
answer 504 and tell the client to retry with the same key. The retry asks the provider again with the same key;
the provider answers with the original result instead of charging again. The mock models the worst case
(`tok_timeout`: charged, response lost) so this path is tested, not assumed.

### Defence in depth against double charging and double booking

Three independent layers: the idempotency record (replays), `UNIQUE (user_id, idempotency_key)` on payments (one
payment row per key even if the record is lost), and `UNIQUE (payment_id)` on bookings (one payment can never
fund two bookings). A test deletes the idempotency record after a successful booking and shows the retry still
returns the same booking and does not refund it.

### No database transaction around the payment call

A transaction held open during a network call pins a connection for as long as the provider takes, and a slow
provider would exhaust the pool. Each step is its own short transaction instead, and the booking transaction runs
only after the charge has returned.

### Paid but the seat is gone: refund, and replay the answer

The 10-minute hold can expire while a user is paying. The database, not Redis, decides whether the booking
succeeds; if it loses, the payment is refunded automatically and the user gets a clear 409 (also stored, so a
retry does not charge again). If the refund call itself fails the payment is marked `REFUND_FAILED`. Other
failures (for example the database being down) do NOT refund: the payment stays `SUCCEEDED` and a retry with the
same key completes the booking.

### The server prices the order

The client sends seat ids, never an amount. The amount is the sum of the seats' prices read by the server, and the
amount stored on first contact is the one used on every retry.

### Per-user idempotency scope (deliberate small deviation)

The original brief said `payments (unique idempotency_key)`. The key is unique per user instead
(`UNIQUE (user_id, idempotency_key)`), so a user can never block or collide with another user's keys.

### "Still processing" is a 409 with Retry-After

A final "seats lost, refunded" and a temporary "your first request is still running" were both 409, told apart
only by their message. The client must treat them oppositely, so the temporary one now carries `Retry-After`.

## Notifications: outbox and Redis Streams

### Transactional outbox instead of publishing from the booking code

Writing to the database and then to Redis are two separate systems, so one can succeed while the other fails:
a crash between them either loses the notification or announces a booking that was rolled back. Instead the
booking transaction also inserts an outbox row (`OutboxService.record` refuses to run outside a transaction),
and a separate worker publishes it. Either both exist or neither does. Trade-off: the notification arrives up to
a polling interval (500 ms) later, and the table grows (old rows are never deleted yet).

### At-least-once delivery, made safe by deduplication

The publisher can crash after the XADD but before marking the row published, and a consumer can crash after
sending but before acknowledging. Both lead to a repeat, so exactly-once is not promised. Instead each outbox id
has a Redis key: "sending" for 60 seconds (a lease, so a crashed consumer's message can be retried soon) and
"sent" for 7 days. A repeat of a sent id is acknowledged and skipped. A test delivers the same entry twice and
expects one notification.

### SKIP LOCKED lets several publishers share the table

The publisher selects unpublished rows with `FOR UPDATE SKIP LOCKED`, so a second instance takes different rows
instead of waiting or sending the same ones. A test runs four publishers at once over 200 rows and expects each
row published exactly once.

### Poison messages go to a dead-letter stream

A message that fails every time would otherwise be retried forever. After `max-deliveries` attempts it is copied
to `stream:booking-events:dlq` and acknowledged, so the consumer group moves on and an operator can inspect it.
Notification logs mask the email address (`j***@example.com`).

## Live seat map

### Live seat updates: best effort, unlike notifications

A missed notification is a real problem, so that path is durable. A missed seat-map update is not: the next
update or a page reload corrects it, and the database still refuses a double booking. So seat updates are
broadcast directly and never fail the request that caused them.

### The WebSocket is public and read-only

The seat map is already public over REST, so connecting needs no token. The server rejects any client SEND and
any subscription outside `/topic/events/{id}/seats`, so a client cannot inject a fake "BOOKED" message or listen
to other traffic. Allowed origins come from `WEBSOCKET_ALLOWED_ORIGINS`.

### Expired holds are not broadcast

Redis expires a hold silently, with no event to hook into. The HELD message carries `expiresAt`, and clients
release the seat when it passes. Trade-off: a client with a wrong clock can show a seat as held a little too
long or too short; booking still goes through the server and the database.

### Snapshot plus live updates on the client

The seat map loads over REST and changes arrive over STOMP. Updates received while a snapshot is loading are
replayed on top of it, a sold seat never reverts, and the map reloads after every reconnect and every 30 seconds.
Expired holds are not broadcast, so the client frees them using `expiresAt`.

## Traffic protection

### Token bucket for rate limiting

A bucket allows a short burst (a page load fires several requests) while capping the sustained rate. A fixed
window counter is simpler but lets a client send twice the limit across a window boundary. The refill and spend
happen in one Lua script using Redis's clock, so parallel requests cannot spend the same token and API instances
with different clocks agree. A test fires 100 simultaneous requests at a bucket of 5 and expects exactly 5.

### The rate limiter fails open

If Redis cannot be reached, requests are allowed and a warning is logged. The limiter protects capacity; it is
not what prevents double booking. Trade-off: no throttling during a Redis outage.

### Waiting room: sorted set plus expiring passes

The queue is a Redis sorted set scored by an arrival counter, which is strictly first come, first served (clock
timestamps could tie or disagree between instances). Admission moves users from the front of the queue to a pass
key with a TTL, in one script, so nobody can be lost between the two. Users poll for their position, which is a
Redis-only read.

### The admission rate is enforced in Redis, not by the scheduler

Each instance runs its own ticker, so a rate based on tick frequency would double with two instances. Instead the
admit script first claims a per-event gate key that lasts one interval. A test calls admission 30 times at once
and expects exactly one batch.

### The waiting room is a switch, off by default

Detecting "high traffic" automatically needs thresholds, hysteresis and a way to handle users already shopping.
A setting is predictable and testable, and an operator turns it on before a big sale. The pass is checked on seat
holds only, before any database work.

## Web app

### The browser keeps the Idempotency-Key until the answer is final

The key is written to `localStorage` before the payment request is sent, and removed only after a definite answer
(booked, declined, seats lost). After a timeout, a network error or a server error the page offers "Retry payment"
with the same key, even after a reload. When unsure it keeps the key: keeping one too long is harmless, dropping
it too early could charge twice. A component test and a real-browser run cover the timeout, reload and retry path.

### No state or data-fetching library

Four pages and one live resource are handled with React state and a reducer. A larger app would benefit from a
query library for caching and retries.

## Observability and load testing

### Business metrics, not only technical ones

Request rates say the server is busy, not whether tickets are being sold correctly. Counters for lost-after-payment
bookings, failed refunds and dead-lettered notifications, and a gauge for the outbox backlog, are the ones an
operator would alert on. There are no alert rules yet.

### The load test is judged by the database

HTTP success rates cannot show a double booking or a charge without a ticket, so `verify.sql` checks ten facts
about the data after each run. The checker itself was tested by planting corrupt rows in a rolled-back transaction.

### Users are created before the measured test

Registering 5000 users hashes 10,000 passwords with BCrypt, which would dominate the results. A Node script does it
first and hands k6 the tokens.

### Containers get copies of files, not folder mounts

Prometheus and Grafana settings are built into small images, and the load test copies its script into the k6
container. Docker therefore needs no access to folders on the developer's machine (macOS protects Documents).
Trade-off: a settings change needs `--build`.

## Delivery

### CI runs the same commands a developer runs

The pipeline calls `./mvnw verify`, `npm test` and `npm run build`, the same commands as the README, so a green
local run predicts a green CI run and there is no separate build logic to maintain. The backend tests start real
database and Redis containers through Testcontainers, which the GitHub runner supports without extra setup.

### The load test in CI checks consistency, not speed

Shared CI machines are too noisy for timing numbers, so a failing threshold there would mostly be luck. The CI job
runs a small version of the load test (300 users, 500 seats) and fails only if the database checks find a
double booking, an unrefunded payment or a missing outbox event. Speed is measured locally and recorded in
[benchmarks.md](benchmarks.md).

### Least privilege and pinned versions in the workflow

The workflow token is read-only, runs are cancelled when a newer push arrives, and every job has a timeout. Actions
are pinned to a major version tag. Pinning to a full commit hash would be stricter, because a tag can be moved if
an action's repository is compromised; it would need a tool such as Dependabot to keep the hashes current.

## Known limitations

Deliberate gaps, kept so the project stays focused. Each is a candidate for future work.

### Booking and payments

- A user can hold many seats and block them for ten minutes. The rate limiter only slows this down; a per-user
  cap on active holds would be needed to stop it.
- Failed refunds are only recorded (`REFUND_FAILED`) and logged. A background reconciliation job would
  retry them and also catch a payment that succeeded when the server crashed before saving the booking.
- Idempotency records are never deleted; production would expire them after about 24 hours.
- The mock provider keeps its state in memory, so a restart forgets past charges.
- No cancellation. When added, it must delete or archive the `booking_seats` rows so the seat can be
  sold again.

### Notifications and live updates

- The in-memory STOMP broker lives inside one JVM. With several API instances an update would only reach
  clients connected to the instance that handled the request; fixing that needs a broker relay or Redis pub/sub.
- Notification order is not guaranteed (retries and several consumers), and nothing needs it.
- The workers poll every 500 ms rather than blocking on Redis, which keeps the code simple at the cost of a
  little idle load.
- A client can miss an update made between subscribing and loading the seat map. The web app reloads the map right
  after subscribing and every 30 seconds, which leaves only a very small window.
- Outbox rows and stream entries are only trimmed (the stream keeps about 10,000); a cleanup job for old
  published rows is future work.

### Traffic protection

- Rate limits apply to logged-in users only. Login and registration are not limited, so password guessing is
  slowed only by BCrypt; limiting by IP address would be the fix.
- People who leave the queue still get admitted in turn and waste that slot until the pass expires. Dropping
  users who stop polling would fix it.
- The waiting room is one setting for all events.
- The Lua scripts build some key names themselves, so they would need hash tags for Redis Cluster.

### Web app

- The access token is in `sessionStorage`, readable by any script on the page. An HttpOnly cookie would be safer
  but needs CSRF protection on the backend.
- Which seats are yours, and an unfinished payment, are remembered per browser only. On another device your held
  seats appear as held by someone else until they expire.
- Hold countdowns compare the server's expiry time with the browser's clock, so a wrong clock shows a wrong time.
- A very small window remains between subscribing and loading in which an update can be missed; the periodic
  reload corrects it.
- Only development serving is set up; there is no production web server for the built files yet.

### Monitoring and load testing

- `/actuator/prometheus` needs no login so Prometheus can read it. It reveals internals, and the API listens on all
  network interfaces, so a real deployment would move it to a private management port.
- Grafana allows anonymous read access and listens on localhost only.
- The load generator shares the machine with the system under test, so latency figures are pessimistic.
- Each user buys at most one seat, and the waiting room is off during the load test.

### Delivery

- There is no deployment step: the project is built to run locally.
- The browser-level checks of the web app were run by hand; CI runs only unit and component tests for it.
- No test coverage report and no dependency vulnerability scan yet.
