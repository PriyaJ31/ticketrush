package com.ticketrush.notification;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.Scheduled;

/**
 * The heartbeat of the pipeline: every poll interval, move outbox rows to the stream and handle stream messages.
 * Switch it off with app.messaging.scheduling-enabled=false (tests do, and drive the two steps by hand).
 */
@Configuration
@ConditionalOnProperty(prefix = "app.messaging", name = "scheduling-enabled", havingValue = "true")
public class MessagingScheduler {

    private static final Logger log = LoggerFactory.getLogger(MessagingScheduler.class);

    private final OutboxPublisher outboxPublisher;
    private final NotificationConsumer notificationConsumer;

    public MessagingScheduler(OutboxPublisher outboxPublisher, NotificationConsumer notificationConsumer) {
        this.outboxPublisher = outboxPublisher;
        this.notificationConsumer = notificationConsumer;
    }

    @Scheduled(fixedDelayString = "${app.messaging.poll-interval}")
    void tick() {
        // Separate try blocks: a Redis problem in one step must not stop the other, or the next tick.
        try {
            outboxPublisher.publishPending();
        } catch (RuntimeException e) {
            log.error("Outbox publishing failed; will retry on the next tick", e);
        }
        try {
            notificationConsumer.poll();
        } catch (RuntimeException e) {
            log.error("Notification polling failed; will retry on the next tick", e);
        }
    }
}
