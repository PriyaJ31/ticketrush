-- Consistency checks for one load-test event. Every row must show 0 violations.
-- Usage: psql -v event_id=123 -f verify.sql
WITH run AS (
    SELECT id, created_at FROM events WHERE id = :event_id
), run_payments AS (
    SELECT p.* FROM payments p
    JOIN users u ON u.id = p.user_id
    JOIN run ON p.created_at >= run.created_at
    WHERE u.email LIKE 'loadtest-%@example.com'
), run_bookings AS (
    SELECT b.* FROM bookings b JOIN run ON b.event_id = run.id
)
SELECT '01 seat sold more than once' AS check_name, count(*) AS violations FROM (
    SELECT seat_id FROM booking_seats WHERE event_id = :event_id GROUP BY seat_id HAVING count(*) > 1) x
UNION ALL
SELECT '02 sold seat not marked BOOKED', count(*) FROM booking_seats bs
    JOIN seats s ON s.id = bs.seat_id WHERE bs.event_id = :event_id AND s.status <> 'BOOKED'
UNION ALL
SELECT '03 BOOKED seat without a booking', count(*) FROM seats s
    WHERE s.event_id = :event_id AND s.status = 'BOOKED'
      AND NOT EXISTS (SELECT 1 FROM booking_seats bs WHERE bs.seat_id = s.id)
UNION ALL
SELECT '04 booking without a successful payment', count(*) FROM run_bookings b
    LEFT JOIN payments p ON p.id = b.payment_id WHERE p.status IS DISTINCT FROM 'SUCCEEDED'
UNION ALL
SELECT '05 money taken but no booking', count(*) FROM run_payments p
    WHERE p.status = 'SUCCEEDED' AND NOT EXISTS (SELECT 1 FROM bookings b WHERE b.payment_id = p.id)
UNION ALL
SELECT '06 payment left unresolved', count(*) FROM run_payments
    WHERE status IN ('PENDING', 'TIMED_OUT', 'REFUND_FAILED')
UNION ALL
SELECT '07 user charged more than once', count(*) FROM (
    SELECT user_id FROM run_payments WHERE status = 'SUCCEEDED' GROUP BY user_id HAVING count(*) > 1) x
UNION ALL
SELECT '08 booking total differs from its seats', count(*) FROM run_bookings b
    WHERE b.total_cents <> (SELECT coalesce(sum(price_cents), 0) FROM booking_seats WHERE booking_id = b.id)
UNION ALL
SELECT '09 booking without exactly one outbox event', count(*) FROM run_bookings b
    WHERE (SELECT count(*) FROM outbox o WHERE o.aggregate_type = 'BOOKING' AND o.aggregate_id = b.id) <> 1
UNION ALL
SELECT '10 outbox event not published', count(*) FROM outbox o
    JOIN run_bookings b ON o.aggregate_type = 'BOOKING' AND o.aggregate_id = b.id WHERE o.published_at IS NULL
ORDER BY 1;
