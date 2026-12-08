package com.ticketrush.waitingroom;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnExpression;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.Scheduled;

/**
 * Polls more often than the admission interval on purpose: the Redis gate sets the rate, this only has to notice
 * promptly when the next batch is due.
 */
@Configuration
@ConditionalOnExpression("${app.waiting-room.enabled} and ${app.waiting-room.scheduling-enabled}")
public class WaitingRoomScheduler {

    private static final Logger log = LoggerFactory.getLogger(WaitingRoomScheduler.class);

    private final WaitingRoomService waitingRoomService;

    public WaitingRoomScheduler(WaitingRoomService waitingRoomService) {
        this.waitingRoomService = waitingRoomService;
    }

    @Scheduled(fixedDelayString = "${app.waiting-room.poll-interval}")
    void tick() {
        try {
            waitingRoomService.admitWaitingUsers();
        } catch (RuntimeException e) {
            log.error("Waiting room admission failed; will retry on the next tick", e);
        }
    }
}
