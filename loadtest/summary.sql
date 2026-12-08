-- What happened to one load-test event.
SELECT (SELECT count(*) FROM seats WHERE event_id = :event_id) AS seats,
       (SELECT count(*) FROM seats WHERE event_id = :event_id AND status = 'BOOKED') AS sold,
       (SELECT count(*) FROM bookings WHERE event_id = :event_id) AS bookings,
       count(*) FILTER (WHERE p.status = 'SUCCEEDED') AS charged,
       count(*) FILTER (WHERE p.status = 'DECLINED') AS declined,
       count(*) FILTER (WHERE p.status = 'REFUNDED') AS refunded
FROM payments p
JOIN users u ON u.id = p.user_id AND u.email LIKE 'loadtest-%@example.com'
WHERE p.created_at >= (SELECT created_at FROM events WHERE id = :event_id);
