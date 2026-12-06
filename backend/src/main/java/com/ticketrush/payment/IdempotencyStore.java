package com.ticketrush.payment;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/**
 * SQL for the idempotency_records table. Plain SQL on purpose: each operation is one atomic statement, and
 * the interesting parts (ON CONFLICT, compare-and-swap) are clearer written out than hidden behind an ORM.
 */
@Repository
public class IdempotencyStore {

    public record Stored(long id, String requestHash, boolean completed, Integer responseStatus,
                         String responseBody, Instant startedAt) {
    }

    private final JdbcTemplate jdbc;

    public IdempotencyStore(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** Claims the key if nobody has. Exactly one of any number of concurrent callers gets an id back. */
    public Optional<Long> tryClaim(Long userId, String key, String requestHash, Instant now) {
        List<Long> ids = jdbc.queryForList("""
                INSERT INTO idempotency_records (user_id, idempotency_key, request_hash, status, created_at)
                VALUES (?, ?, ?, 'IN_PROGRESS', ?)
                ON CONFLICT (user_id, idempotency_key) DO NOTHING
                RETURNING id""", Long.class, userId, key, requestHash, at(now));
        return ids.stream().findFirst();
    }

    public Optional<Stored> find(Long userId, String key) {
        return jdbc.query("""
                SELECT id, request_hash, status, response_status, response_body, created_at
                FROM idempotency_records WHERE user_id = ? AND idempotency_key = ?""",
                (rs, i) -> new Stored(rs.getLong("id"), rs.getString("request_hash"),
                        "COMPLETED".equals(rs.getString("status")),
                        (Integer) rs.getObject("response_status"), rs.getString("response_body"),
                        rs.getObject("created_at", OffsetDateTime.class).toInstant()),
                userId, key).stream().findFirst();
    }

    /** Compare-and-swap: only one caller can move a stale record's start time, so only one takes it over. */
    public boolean takeOver(long id, Instant seenStartedAt, Instant now) {
        return jdbc.update("""
                UPDATE idempotency_records SET created_at = ?
                WHERE id = ? AND status = 'IN_PROGRESS' AND created_at = ?""",
                at(now), id, at(seenStartedAt)) == 1;
    }

    public void complete(long id, int responseStatus, String responseBody, Instant now) {
        jdbc.update("""
                UPDATE idempotency_records
                SET status = 'COMPLETED', response_status = ?, response_body = ?, completed_at = ?
                WHERE id = ?""", responseStatus, responseBody, at(now), id);
    }

    /** Frees the key so the client can retry with it. Never deletes a completed record. */
    public void release(long id) {
        jdbc.update("DELETE FROM idempotency_records WHERE id = ? AND status = 'IN_PROGRESS'", id);
    }

    private static OffsetDateTime at(Instant instant) {
        return OffsetDateTime.ofInstant(instant, ZoneOffset.UTC);
    }
}
