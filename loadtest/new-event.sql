-- A fresh 500-seat event for one load-test run (25 rows of 20). Prints only the new event id.
WITH event AS (
    INSERT INTO events (name, venue, description, starts_at)
    VALUES ('Load test ' || to_char(now(), 'YYYY-MM-DD HH24:MI:SS'), 'Benchmark Hall',
            'Created by loadtest/run.sh', now() + interval '30 days')
    RETURNING id
), seats_created AS (
    INSERT INTO seats (event_id, row_label, seat_number, price_cents)
    SELECT event.id, chr(64 + r), n, 8000
    FROM event, generate_series(1, 25) AS r, generate_series(1, 20) AS n
)
SELECT id FROM event;
