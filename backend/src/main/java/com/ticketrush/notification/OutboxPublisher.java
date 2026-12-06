package com.ticketrush.notification;

import java.time.Clock;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * The relay half of the outbox: copies unpublished outbox rows onto a Redis Stream.
 *
 * <p>Delivery is AT LEAST ONCE. Each batch runs in one transaction: lock rows, XADD them, mark them published.
 * If XADD fails the transaction rolls back and the rows are retried. If the process dies after XADD but before the
 * commit, the rows are published again next time. Consumers must therefore tolerate duplicates.
 */
@Component
public class OutboxPublisher {

    private static final Logger log = LoggerFactory.getLogger(OutboxPublisher.class);
    private static final int MAX_BATCHES_PER_RUN = 20;
    private static final long STREAM_MAX_LENGTH = 10_000;

    private final OutboxStore store;
    private final StringRedisTemplate redis;
    private final TransactionTemplate transactionTemplate;
    private final MessagingProperties properties;
    private final Clock clock;

    public OutboxPublisher(OutboxStore store, StringRedisTemplate redis, TransactionTemplate transactionTemplate,
                           MessagingProperties properties, Clock clock) {
        this.store = store;
        this.redis = redis;
        this.transactionTemplate = transactionTemplate;
        this.properties = properties;
        this.clock = clock;
    }

    /** Publishes everything pending (up to a cap per run) and returns how many events were published. */
    public int publishPending() {
        int total = 0;
        for (int batch = 0; batch < MAX_BATCHES_PER_RUN; batch++) {
            Integer published = transactionTemplate.execute(status -> publishOneBatch());
            total += published == null ? 0 : published;
            if (published == null || published < properties.batchSize()) {
                break;
            }
        }
        if (total > 0) {
            log.info("Outbox published {} event(s) to {}", total, BookingEventsStream.STREAM);
        }
        return total;
    }

    private int publishOneBatch() {
        List<OutboxStore.Row> rows = store.lockUnpublished(properties.batchSize());
        if (rows.isEmpty()) {
            return 0;
        }
        for (OutboxStore.Row row : rows) {
            Map<String, String> fields = new LinkedHashMap<>();
            fields.put("outboxId", String.valueOf(row.id()));
            fields.put("aggregateType", row.aggregateType());
            fields.put("aggregateId", String.valueOf(row.aggregateId()));
            fields.put("eventType", row.eventType());
            fields.put("payload", row.payload());
            redis.opsForStream().add(BookingEventsStream.STREAM, fields);
        }
        store.markPublished(rows.stream().map(OutboxStore.Row::id).toList(), Instant.now(clock));
        redis.opsForStream().trim(BookingEventsStream.STREAM, STREAM_MAX_LENGTH, true);
        return rows.size();
    }
}
