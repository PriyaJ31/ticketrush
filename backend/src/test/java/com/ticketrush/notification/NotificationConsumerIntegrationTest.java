package com.ticketrush.notification;

import static org.assertj.core.api.Assertions.assertThat;

import com.ticketrush.Concurrently;
import com.ticketrush.TestFixtures;
import com.ticketrush.TestFixtures.TestEvent;
import com.ticketrush.TestFixtures.TestUser;
import com.ticketrush.TestcontainersConfiguration;
import com.ticketrush.auth.AuthService;
import com.ticketrush.booking.BookingResponse;
import com.ticketrush.booking.BookingWriter;
import com.ticketrush.event.EventService;
import com.ticketrush.seat.SeatService;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.IntStream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.data.domain.Range;
import org.springframework.data.redis.connection.stream.MapRecord;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;

/** The consumer group: delivery, duplicates, failures, retries, dead letters and sharing work between consumers. */
@SpringBootTest
@Import({TestcontainersConfiguration.class, TestFixtures.class, RecordingNotificationSender.Config.class})
class NotificationConsumerIntegrationTest {

    @Autowired
    private com.ticketrush.common.AppMetrics metrics;
    @Autowired
    private TestFixtures fixtures;
    @Autowired
    private BookingWriter bookingWriter;
    @Autowired
    private OutboxPublisher publisher;
    @Autowired
    private OutboxService outboxService;
    @Autowired
    private NotificationConsumer consumer;
    @Autowired
    private RecordingNotificationSender sender;
    @Autowired
    private StringRedisTemplate redis;
    @Autowired
    private TransactionTemplate tx;
    @Autowired
    private AuthService authService;
    @Autowired
    private EventService eventService;
    @Autowired
    private SeatService seatService;
    @Autowired
    private JsonMapper jsonMapper;
    @Autowired
    private MessagingProperties properties;

    /** Starts every test from a quiet stream: handle or dead-letter anything an earlier test left behind. */
    @BeforeEach
    void drain() {
        publisher.publishPending();
        for (int i = 0; i < 6; i++) {
            consumer.poll();
        }
        sender.sent.clear();
        sender.failNext(0);
    }

    private long pendingCount() {
        return redis.opsForStream().pending(BookingEventsStream.STREAM, BookingEventsStream.CONSUMER_GROUP)
                .getTotalPendingMessages();
    }

    private BookingResponse makeBooking(TestEvent event, TestUser user, int seatIndex) {
        return bookingWriter.book(user.id(), event.id(), List.of(event.seatId(seatIndex)),
                fixtures.newPayment(user, 5_000));
    }

    @Test
    void aBookingProducesExactlyOneMaskedNotification() {
        TestEvent event = fixtures.newEvent(2);
        TestUser user = fixtures.newUser();
        BookingResponse booking = makeBooking(event, user, 1);
        publisher.publishPending();

        int sentCount = consumer.poll();

        assertThat(sentCount).isEqualTo(1);
        assertThat(sender.sent).hasSize(1);
        Notification notification = sender.sent.get(0);
        assertThat(notification.userId()).isEqualTo(user.id());
        assertThat(notification.to()).isEqualTo("f***@example.com");
        assertThat(notification.subject()).isEqualTo("Booking #" + booking.id() + " confirmed");
        assertThat(notification.body()).contains(event.event().getName()).contains("seats A2");
        assertThat(pendingCount()).as("acknowledged").isZero();
    }

    @Test
    void aDuplicateStreamEntryDoesNotSendTwice() {
        TestEvent event = fixtures.newEvent(1);
        TestUser user = fixtures.newUser();
        BookingResponse booking = makeBooking(event, user, 0);
        publisher.publishPending();
        // Simulate the publisher crashing after XADD but before marking the row: the same event appears again.
        MapRecord<String, Object, Object> original = redis.opsForStream()
                .range(BookingEventsStream.STREAM, Range.unbounded()).stream()
                .filter(r -> String.valueOf(booking.id()).equals(String.valueOf(r.getValue().get("aggregateId")))
                        && "BOOKING".equals(r.getValue().get("aggregateType")))
                .findFirst().orElseThrow();
        redis.opsForStream().add(BookingEventsStream.STREAM, Map.of(
                "outboxId", String.valueOf(original.getValue().get("outboxId")),
                "aggregateType", "BOOKING", "aggregateId", String.valueOf(booking.id()),
                "eventType", "BOOKING_CONFIRMED", "payload", String.valueOf(original.getValue().get("payload"))));

        consumer.poll();
        consumer.poll();

        assertThat(sender.sent).as("sent once despite two deliveries").hasSize(1);
        assertThat(pendingCount()).as("both deliveries acknowledged").isZero();
    }

    @Test
    void aFailedSendStaysPendingAndSucceedsOnRetry() {
        TestEvent event = fixtures.newEvent(1);
        TestUser user = fixtures.newUser();
        makeBooking(event, user, 0);
        publisher.publishPending();
        sender.failNext(1);

        assertThat(consumer.consumeNew()).as("first attempt fails").isZero();
        assertThat(sender.sent).isEmpty();
        assertThat(pendingCount()).as("not acknowledged, so it can be retried").isEqualTo(1);

        assertThat(consumer.retryPending()).as("retry succeeds").isEqualTo(1);
        assertThat(sender.sent).hasSize(1);
        assertThat(pendingCount()).isZero();
    }

    @Test
    void aPoisonMessageIsDeadLetteredAfterTheMaximumDeliveries() {
        String outboxId = "poison-" + UUID.randomUUID();
        redis.opsForStream().add(BookingEventsStream.STREAM, Map.of(
                "outboxId", outboxId, "aggregateType", "BOOKING", "aggregateId", "1",
                "eventType", "BOOKING_CONFIRMED", "payload", "this is not json"));

        for (int attempt = 0; attempt < properties.maxDeliveries() + 3; attempt++) {
            consumer.poll();
        }

        List<MapRecord<String, Object, Object>> deadLetters = redis.opsForStream()
                .range(BookingEventsStream.DEAD_LETTER_STREAM, Range.unbounded()).stream()
                .filter(r -> outboxId.equals(String.valueOf(r.getValue().get("outboxId"))))
                .toList();
        assertThat(deadLetters).hasSize(1);
        assertThat(deadLetters.get(0).getValue()).containsKeys("originalStreamId", "deliveries");
        assertThat(sender.sent).isEmpty();
        assertThat(pendingCount()).as("removed from the pending list").isZero();
    }

    @Test
    void twoConsumersInOneGroupSendEveryMessageExactlyOnce() throws Exception {
        TestEvent event = fixtures.newEvent(1);
        TestUser user = fixtures.newUser();
        long firstBookingId = 9_000_000L + (long) (Math.random() * 1_000_000);
        int messages = 120;
        IntStream.range(0, messages).forEach(i -> tx.executeWithoutResult(s -> outboxService.record(
                OutboxService.BOOKING, firstBookingId + i, OutboxService.BOOKING_CONFIRMED,
                new BookingConfirmedPayload(firstBookingId + i, user.id(), event.id(), 1L,
                        List.of(event.seatId(0)), 5_000))));
        publisher.publishPending();
        NotificationConsumer first = new NotificationConsumer(redis, sender, authService, eventService,
                seatService, jsonMapper, properties, metrics, "consumer-1");
        NotificationConsumer second = new NotificationConsumer(redis, sender, authService, eventService,
                seatService, jsonMapper, properties, metrics, "consumer-2");

        Concurrently.run(2, i -> () -> {
            NotificationConsumer mine = i == 0 ? first : second;
            for (int pass = 0; pass < 10; pass++) {
                mine.poll();
            }
            return null;
        });

        List<String> subjects = sender.sent.stream().map(Notification::subject).toList();
        assertThat(subjects).hasSize(messages).doesNotHaveDuplicates();
        assertThat(pendingCount()).isZero();
    }
}
