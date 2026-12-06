package com.ticketrush.notification;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.ticketrush.Concurrently;
import com.ticketrush.TestFixtures;
import com.ticketrush.TestFixtures.TestEvent;
import com.ticketrush.TestFixtures.TestUser;
import com.ticketrush.TestcontainersConfiguration;
import com.ticketrush.booking.BookingResponse;
import com.ticketrush.booking.BookingWriter;
import com.ticketrush.common.ConflictException;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.data.domain.Range;
import org.springframework.data.redis.connection.stream.MapRecord;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.IllegalTransactionStateException;
import org.springframework.transaction.support.TransactionTemplate;

/** The outbox: written with the booking, relayed to a Redis Stream by the publisher. Pollers are off; tests drive it. */
@SpringBootTest
@Import({TestcontainersConfiguration.class, TestFixtures.class})
class OutboxIntegrationTest {

    @Autowired
    private TestFixtures fixtures;
    @Autowired
    private BookingWriter bookingWriter;
    @Autowired
    private OutboxService outboxService;
    @Autowired
    private OutboxPublisher publisher;
    @Autowired
    private OutboxStore store;
    @Autowired
    private TransactionTemplate tx;
    @Autowired
    private StringRedisTemplate redis;
    @Autowired
    private JdbcTemplate jdbc;

    private int countOutbox() {
        return jdbc.queryForObject("SELECT count(*) FROM outbox", Integer.class);
    }

    private void recordInTransaction(String aggregateType, long aggregateId) {
        tx.executeWithoutResult(s -> outboxService.record(aggregateType, aggregateId,
                OutboxService.BOOKING_CONFIRMED, Map.of("n", aggregateId)));
    }

    private List<MapRecord<String, Object, Object>> streamEntriesOf(String aggregateType) {
        return redis.opsForStream().range(BookingEventsStream.STREAM, Range.unbounded()).stream()
                .filter(r -> aggregateType.equals(r.getValue().get("aggregateType")))
                .toList();
    }

    @Test
    void aBookingWritesExactlyOneOutboxRowWithTheRightPayload() {
        TestEvent event = fixtures.newEvent(2);
        TestUser user = fixtures.newUser();

        BookingResponse booking = bookingWriter.book(user.id(), event.id(),
                List.of(event.seatId(0), event.seatId(1)), fixtures.newPayment(user, 10_000));

        List<Map<String, Object>> rows = jdbc.queryForList("""
                SELECT event_type, payload->>'userId' AS user_id, payload->>'eventId' AS event_id,
                       jsonb_array_length(payload->'seatIds') AS seats, published_at
                FROM outbox WHERE aggregate_type = 'BOOKING' AND aggregate_id = ?""", booking.id());
        assertThat(rows).hasSize(1);
        assertThat(rows.get(0))
                .containsEntry("event_type", "BOOKING_CONFIRMED")
                .containsEntry("user_id", String.valueOf(user.id()))
                .containsEntry("event_id", String.valueOf(event.id()))
                .containsEntry("seats", 2)
                .containsEntry("published_at", null);
    }

    @Test
    void bookingsThatLoseARaceLeaveNoOutboxRowBehind() throws Exception {
        TestEvent event = fixtures.newEvent(1);
        List<TestUser> users = fixtures.newUsers(60);
        List<Long> payments = users.stream().map(u -> fixtures.newPayment(u, 5_000)).toList();
        int before = countOutbox();

        List<Boolean> won = Concurrently.run(users.size(), i -> () -> {
            try {
                bookingWriter.book(users.get(i).id(), event.id(), List.of(event.seatId(0)), payments.get(i));
                return true;
            } catch (ConflictException e) {
                return false;
            }
        });

        assertThat(won.stream().filter(w -> w)).hasSize(1);
        // 59 transactions rolled back: their outbox inserts must have rolled back with them.
        assertThat(countOutbox() - before).as("outbox rows created").isEqualTo(1);
    }

    @Test
    void recordingOutsideATransactionIsRefused() {
        assertThatThrownBy(() -> outboxService.record("BOOKING", 1L, OutboxService.BOOKING_CONFIRMED, Map.of()))
                .isInstanceOf(IllegalTransactionStateException.class);
    }

    @Test
    void publisherMovesPendingRowsToTheStreamAndMarksThemPublished() {
        String type = "T-" + UUID.randomUUID();
        recordInTransaction(type, 1L);
        recordInTransaction(type, 2L);

        int published = publisher.publishPending();

        assertThat(published).isGreaterThanOrEqualTo(2);
        List<MapRecord<String, Object, Object>> entries = streamEntriesOf(type);
        assertThat(entries).hasSize(2);
        assertThat(entries.get(0).getValue()).containsKeys("outboxId", "eventType", "aggregateId", "payload");
        assertThat(entries.get(0).getValue()).containsEntry("eventType", "BOOKING_CONFIRMED");
        assertThat(store.countUnpublished()).isZero();
        assertThat(publisher.publishPending()).as("nothing left to publish").isZero();
        assertThat(streamEntriesOf(type)).as("no duplicates on a second run").hasSize(2);
    }

    @Test
    void aLargeBacklogIsPublishedInBatchesInOneRun() {
        String type = "T-" + UUID.randomUUID();
        IntStream.range(0, 120).forEach(i -> recordInTransaction(type, i));

        publisher.publishPending();

        assertThat(streamEntriesOf(type)).hasSize(120);
        assertThat(store.countUnpublished()).isZero();
    }

    @Test
    void fourPublishersRacingPublishEveryRowExactlyOnce() throws Exception {
        String type = "T-" + UUID.randomUUID();
        IntStream.range(0, 200).forEach(i -> recordInTransaction(type, i));

        Concurrently.run(4, i -> publisher::publishPending);

        List<MapRecord<String, Object, Object>> entries = streamEntriesOf(type);
        assertThat(entries).hasSize(200);
        assertThat(entries.stream().map(r -> r.getValue().get("outboxId")).distinct())
                .as("no row was published twice").hasSize(200);
        assertThat(store.countUnpublished()).isZero();
    }
}
