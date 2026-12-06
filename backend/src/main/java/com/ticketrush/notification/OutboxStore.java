package com.ticketrush.notification;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Collection;
import java.util.List;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/**
 * SQL for the outbox table. Plain SQL because JSONB handling and FOR UPDATE SKIP LOCKED are clearer written out.
 * Every method joins the caller's transaction when there is one, so an insert here commits or rolls back
 * together with the booking that caused it.
 */
@Repository
public class OutboxStore {

    public record Row(long id, String aggregateType, long aggregateId, String eventType, String payload) {
    }

    private final JdbcTemplate jdbc;

    public OutboxStore(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public void insert(String aggregateType, long aggregateId, String eventType, String payloadJson, Instant now) {
        jdbc.update("""
                INSERT INTO outbox (aggregate_type, aggregate_id, event_type, payload, created_at)
                VALUES (?, ?, ?, ?::jsonb, ?)""",
                aggregateType, aggregateId, eventType, payloadJson, OffsetDateTime.ofInstant(now, ZoneOffset.UTC));
    }

    /**
     * Locks up to {@code limit} unpublished rows, oldest first. SKIP LOCKED means rows another worker already
     * holds are passed over instead of waited for, so several workers never publish the same row at once.
     * Must run inside a transaction: the locks last until it ends.
     */
    public List<Row> lockUnpublished(int limit) {
        return jdbc.query("""
                SELECT id, aggregate_type, aggregate_id, event_type, payload::text AS payload
                FROM outbox WHERE published_at IS NULL
                ORDER BY id LIMIT ? FOR UPDATE SKIP LOCKED""",
                (rs, i) -> new Row(rs.getLong("id"), rs.getString("aggregate_type"), rs.getLong("aggregate_id"),
                        rs.getString("event_type"), rs.getString("payload")),
                limit);
    }

    public void markPublished(Collection<Long> ids, Instant now) {
        OffsetDateTime at = OffsetDateTime.ofInstant(now, ZoneOffset.UTC);
        jdbc.batchUpdate("UPDATE outbox SET published_at = ? WHERE id = ?",
                ids.stream().map(id -> new Object[] {at, id}).toList());
    }

    public int countUnpublished() {
        Integer count = jdbc.queryForObject("SELECT count(*) FROM outbox WHERE published_at IS NULL", Integer.class);
        return count == null ? 0 : count;
    }
}
