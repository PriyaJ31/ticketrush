# Load test results

Measured on 2026-12-07 on one Apple Silicon laptop (10 cores, 16 GB; Docker limited to 8 GB). The API (one
instance, JVM on the host), PostgreSQL, Redis and the k6 load generator all shared that machine.

**Scenario** (`loadtest/booking-rush.js`): each of 5000 distinct users loads the seat map, tries up to 5 times to
hold a free seat out of 500, then pays. About 5% use a declined card; about 10% of buyers send the same payment a
second time with the same `Idempotency-Key`.

## 5000 users at once, 500 seats

| | Run A (default) | Run B (DB pool 30) |
|---|---|---|
| Seats sold / bookings / successful charges | 500 / 500 / 500 | 500 / 500 / 500 |
| Seats sold twice | 0 | 0 |
| All ten database checks (`verify.sql`) | pass | pass |
| Unexpected responses | 0 of 30,319 | 0 of 26,548 |
| Requests per second | 1180 | 1114 |
| Latency, all requests: median / p95 / p99 | 3.3 s / 5.0 s / 5.3 s | 3.3 s / 5.4 s / 5.9 s |
| Booking latency: median / p95 | 5.1 s / 5.7 s | 3.9 s / 6.7 s |

An earlier attempt at run B had **7 unexpected responses out of 30,737**. Its database checks passed and the app
logged no errors, but the script did not yet record what those responses were. They did not recur; the cause is
unknown.

## Where the time went

During run A all 200 web server threads were busy, all 10 database connections were in use with up to 188 threads
waiting for one, and machine CPU reached 100%. Raising the pool to 30 (run B) did **not** improve latency or
throughput, so connections were not the real limit. The likely limit is CPU, which the load generator was
competing for (k6 used up to about 6 cores), but that has not been isolated by running k6 on a second machine.

These latencies are therefore a worst case for this setup, not a capacity figure for the application. Latency in
Grafana is lower than here because the server starts timing only when a thread picks a request up.

## Making holds expire during payment

In a normal run Redis holds turn competitors away before payment, so the database's own protection is rarely
needed. This run forces it: holds last 1 second and the payment provider takes 1.5 seconds
(`HOLD_TTL_SECONDS=1 PAYMENT_MOCK_LATENCY_MS=1500 PAYMENT_TIMEOUT_MS=10000`), with 5000 users, 200 at once and no
pause before paying.

| Result | |
|---|---|
| Bookings | 500 |
| Seats sold twice | 0 |
| **Paid, then refused by the database and refunded** | **144** |
| Unexpected responses | 0 of 6,470 |
| All ten database checks | pass |

The same settings with 5000 users **at once** passed the checks but tested nothing extra: requests queued for
longer than the hold, so every late payment was refused before any money moved (0 refunds).

## Reproducing

```bash
./loadtest/run.sh
USERS=5000 VUS=200 THINK_SECONDS=0 ./loadtest/run.sh
```

For the second, start the API with the three settings above. Each run creates a new event and checks only it.
These are single runs, so expect variation of at least several percent.
