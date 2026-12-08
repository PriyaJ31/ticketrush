package com.ticketrush.notification;

import com.ticketrush.common.AppMetrics;
import com.ticketrush.auth.AuthService;
import com.ticketrush.auth.UserResponse;
import com.ticketrush.event.EventService;
import com.ticketrush.seat.SeatInfo;
import com.ticketrush.seat.SeatService;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.Range;
import org.springframework.data.redis.RedisSystemException;
import org.springframework.data.redis.connection.stream.Consumer;
import org.springframework.data.redis.connection.stream.MapRecord;
import org.springframework.data.redis.connection.stream.PendingMessage;
import org.springframework.data.redis.connection.stream.PendingMessages;
import org.springframework.data.redis.connection.stream.ReadOffset;
import org.springframework.data.redis.connection.stream.StreamOffset;
import org.springframework.data.redis.connection.stream.StreamReadOptions;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

/**
 * Reads booking events from the Redis Stream as a member of a consumer group and sends notifications.
 *
 * <ul>
 *   <li>Each message goes to ONE consumer of the group, so running several app instances shares the work.</li>
 *   <li>A message is acknowledged only after it was handled. A failure leaves it pending, and {@link #retryPending}
 *       tries again, and finally dead-letters it so one poison message cannot block the rest.</li>
 *   <li>The stream is at-least-once, so duplicates are possible. A per-event marker in Redis makes sure the
 *       notification is sent once.</li>
 * </ul>
 */
@Component
public class NotificationConsumer {

    private static final Logger log = LoggerFactory.getLogger(NotificationConsumer.class);
    private static final String DEDUPE_PREFIX = "notif:event:";
    private static final Duration SENDING_LEASE = Duration.ofSeconds(60);
    private static final Duration SENT_MEMORY = Duration.ofDays(7);

    private final StringRedisTemplate redis;
    private final NotificationSender sender;
    private final AuthService authService;
    private final EventService eventService;
    private final SeatService seatService;
    private final JsonMapper jsonMapper;
    private final MessagingProperties properties;
    private final AppMetrics metrics;
    private final String consumerName;
    private volatile boolean groupReady;

    @Autowired
    public NotificationConsumer(StringRedisTemplate redis, NotificationSender sender, AuthService authService,
                                EventService eventService, SeatService seatService, JsonMapper jsonMapper,
                                MessagingProperties properties, AppMetrics metrics) {
        this(redis, sender, authService, eventService, seatService, jsonMapper, properties, metrics,
                "notifier-" + UUID.randomUUID());
    }

    /** Lets tests run several named consumers in one group. */
    NotificationConsumer(StringRedisTemplate redis, NotificationSender sender, AuthService authService,
                         EventService eventService, SeatService seatService, JsonMapper jsonMapper,
                         MessagingProperties properties, AppMetrics metrics, String consumerName) {
        this.metrics = metrics;
        this.redis = redis;
        this.sender = sender;
        this.authService = authService;
        this.eventService = eventService;
        this.seatService = seatService;
        this.jsonMapper = jsonMapper;
        this.properties = properties;
        this.consumerName = consumerName;
    }

    /** One pass: handle new messages, then retry or dead-letter old failures. Returns notifications sent. */
    public int poll() {
        return consumeNew() + retryPending();
    }

    /** Reads messages nobody has received yet (XREADGROUP with ">") and handles them. */
    public int consumeNew() {
        ensureGroup();
        try {
            List<MapRecord<String, Object, Object>> records = redis.opsForStream().read(
                    Consumer.from(BookingEventsStream.CONSUMER_GROUP, consumerName),
                    StreamReadOptions.empty().count(properties.batchSize()),
                    StreamOffset.create(BookingEventsStream.STREAM, ReadOffset.lastConsumed()));
            int sent = 0;
            for (MapRecord<String, Object, Object> record : records == null ? List.<MapRecord<String, Object, Object>>of() : records) {
                if (handle(record)) {
                    sent++;
                }
            }
            return sent;
        } catch (RedisSystemException e) {
            resetGroupIfMissing(e);
            throw e;
        }
    }

    /**
     * Messages that were delivered but never acknowledged (the handler failed, or the consumer died). After
     * {@code retry-after} they are claimed and tried again; after {@code max-deliveries} they are dead-lettered.
     */
    public int retryPending() {
        ensureGroup();
        int sent = 0;
        try {
            PendingMessages pending = redis.opsForStream().pending(
                    BookingEventsStream.STREAM, BookingEventsStream.CONSUMER_GROUP,
                    Range.unbounded(), properties.batchSize());
            for (PendingMessage message : pending) {
                if (message.getElapsedTimeSinceLastDelivery().compareTo(properties.retryAfter()) < 0) {
                    continue; // another consumer may still be working on it
                }
                if (message.getTotalDeliveryCount() >= properties.maxDeliveries()) {
                    deadLetter(message);
                    continue;
                }
                List<MapRecord<String, Object, Object>> claimed = redis.opsForStream().claim(
                        BookingEventsStream.STREAM, BookingEventsStream.CONSUMER_GROUP, consumerName,
                        properties.retryAfter(), message.getId());
                for (MapRecord<String, Object, Object> record : claimed) {
                    if (handle(record)) {
                        sent++;
                    }
                }
            }
        } catch (RedisSystemException e) {
            resetGroupIfMissing(e);
            throw e;
        }
        return sent;
    }

    /** Returns true if a notification was sent. Acknowledges on success and on a harmless duplicate. */
    private boolean handle(MapRecord<String, Object, Object> record) {
        Map<Object, Object> fields = record.getValue();
        String dedupeKey = DEDUPE_PREFIX + fields.get("outboxId");
        // Claim the right to send. The short "sending" lease means a crash after this line only delays a retry.
        if (!Boolean.TRUE.equals(redis.opsForValue().setIfAbsent(dedupeKey, "sending", SENDING_LEASE))) {
            if ("sent".equals(redis.opsForValue().get(dedupeKey))) {
                acknowledge(record);
                log.info("Duplicate event outboxId={} ignored", fields.get("outboxId"));
            } // else: another consumer is sending it right now; leave it pending and look again later
            return false;
        }
        try {
            BookingConfirmedPayload payload = jsonMapper.readValue(
                    String.valueOf(fields.get("payload")), BookingConfirmedPayload.class);
            sender.send(compose(payload));
            redis.opsForValue().set(dedupeKey, "sent", SENT_MEMORY);
            acknowledge(record);
            metrics.notification(AppMetrics.Notification.SENT);
            return true;
        } catch (RuntimeException e) {
            redis.delete(dedupeKey); // release the claim so the retry can run
            metrics.notification(AppMetrics.Notification.FAILED);
            log.warn("Notification failed for outboxId={}; it will be retried", fields.get("outboxId"), e);
            return false;
        }
    }

    private Notification compose(BookingConfirmedPayload payload) {
        UserResponse user = authService.getUser(payload.userId());
        String eventName = eventService.getEvent(payload.eventId()).name();
        String seats = seatService.describe(payload.seatIds()).values().stream()
                .sorted(java.util.Comparator.comparing(SeatInfo::row).thenComparingInt(SeatInfo::number))
                .map(s -> s.row() + s.number())
                .collect(Collectors.joining(", "));
        String total = String.format("%d.%02d", payload.totalCents() / 100, payload.totalCents() % 100);
        return new Notification(payload.userId(), maskEmail(user.email()),
                "Booking #" + payload.bookingId() + " confirmed",
                "You are booked for " + eventName + ", seats " + seats + ". Total paid: " + total + ".");
    }

    private void deadLetter(PendingMessage message) {
        List<MapRecord<String, Object, Object>> found = redis.opsForStream()
                .range(BookingEventsStream.STREAM, Range.just(message.getIdAsString()));
        if (!found.isEmpty()) {
            Map<String, String> copy = new LinkedHashMap<>();
            found.get(0).getValue().forEach((k, v) -> copy.put(String.valueOf(k), String.valueOf(v)));
            copy.put("originalStreamId", message.getIdAsString());
            copy.put("deliveries", String.valueOf(message.getTotalDeliveryCount()));
            redis.opsForStream().add(BookingEventsStream.DEAD_LETTER_STREAM, copy);
        }
        redis.opsForStream().acknowledge(BookingEventsStream.STREAM, BookingEventsStream.CONSUMER_GROUP,
                message.getId());
        metrics.notification(AppMetrics.Notification.DEAD_LETTERED);
        log.error("Message {} dead-lettered after {} deliveries", message.getIdAsString(),
                message.getTotalDeliveryCount());
    }

    private void acknowledge(MapRecord<String, Object, Object> record) {
        redis.opsForStream().acknowledge(BookingEventsStream.STREAM, BookingEventsStream.CONSUMER_GROUP,
                record.getId());
    }

    /** Creates the consumer group (and the stream, if absent) the first time. Safe to call repeatedly. */
    private void ensureGroup() {
        if (groupReady) {
            return;
        }
        try {
            redis.execute((org.springframework.data.redis.core.RedisCallback<String>) connection ->
                    connection.streamCommands().xGroupCreate(
                            BookingEventsStream.STREAM.getBytes(StandardCharsets.UTF_8),
                            BookingEventsStream.CONSUMER_GROUP, ReadOffset.from("0"), true));
        } catch (RuntimeException e) {
            if (!String.valueOf(rootMessage(e)).contains("BUSYGROUP")) {
                throw e; // anything other than "group already exists" is a real problem
            }
        }
        groupReady = true;
    }

    private void resetGroupIfMissing(RedisSystemException e) {
        if (String.valueOf(rootMessage(e)).contains("NOGROUP")) {
            groupReady = false; // the stream was deleted; recreate the group on the next pass
        }
    }

    private static String rootMessage(Throwable t) {
        Throwable root = t;
        while (root.getCause() != null) {
            root = root.getCause();
        }
        return root.getMessage();
    }

    /** a***@example.com: enough to recognise, not enough to leak the address into logs. */
    static String maskEmail(String email) {
        int at = email.indexOf('@');
        return at <= 1 ? "***" + email.substring(Math.max(at, 0)) : email.charAt(0) + "***" + email.substring(at);
    }
}
