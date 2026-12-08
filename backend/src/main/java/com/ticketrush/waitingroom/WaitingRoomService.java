package com.ticketrush.waitingroom;

import com.ticketrush.common.AppMetrics;
import com.ticketrush.event.EventService;
import java.time.Clock;
import java.time.Instant;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

/** Business rules of the waiting room. When it is switched off, everyone counts as admitted. */
@Service
public class WaitingRoomService {

    private static final Logger log = LoggerFactory.getLogger(WaitingRoomService.class);

    private final WaitingRoomRepository repository;
    private final WaitingRoomProperties properties;
    private final EventService eventService;
    private final AppMetrics metrics;
    private final Clock clock;

    public WaitingRoomService(WaitingRoomRepository repository, WaitingRoomProperties properties,
                              EventService eventService, AppMetrics metrics, Clock clock) {
        this.metrics = metrics;
        this.repository = repository;
        this.properties = properties;
        this.eventService = eventService;
        this.clock = clock;
    }

    /** Idempotent: joining again keeps your place. Unknown events are 404, so no queue is created for them. */
    public WaitingRoomStatusResponse join(Long userId, Long eventId) {
        eventService.getEvent(eventId);
        if (!properties.enabled()) {
            return notRequired(eventId);
        }
        return toResponse(eventId, repository.lookUp(eventId, userId, true));
    }

    /** Polled by waiting clients, so it only reads Redis. */
    public WaitingRoomStatusResponse status(Long userId, Long eventId) {
        if (!properties.enabled()) {
            return notRequired(eventId);
        }
        return toResponse(eventId, repository.lookUp(eventId, userId, false));
    }

    public void requireAdmitted(Long userId, Long eventId) {
        if (properties.enabled() && !repository.isAdmitted(eventId, userId)) {
            throw new NotAdmittedException(eventId);
        }
    }

    /** One scheduler tick: give each non-empty queue its chance to admit a batch. */
    public long admitWaitingUsers() {
        long total = 0;
        for (Long eventId : repository.eventsWithQueues()) {
            total += admit(eventId);
        }
        return total;
    }

    long admit(Long eventId) {
        long admitted = repository.admitNext(eventId, properties.admitBatch(), properties.admitInterval(),
                properties.admissionTtl());
        if (admitted > 0) {
            metrics.admitted(admitted);
            log.info("Admitted {} users from the waiting room eventId={}", admitted, eventId);
        }
        return admitted;
    }

    private WaitingRoomStatusResponse toResponse(Long eventId, WaitingRoomRepository.Place place) {
        return switch (place.status()) {
            case ADMITTED -> new WaitingRoomStatusResponse(eventId, QueueStatus.ADMITTED, null, null,
                    Instant.now(clock).plusMillis(place.value()));
            case WAITING -> {
                long position = place.value() + 1;
                long intervals = (position + properties.admitBatch() - 1) / properties.admitBatch();
                long waitSeconds = (intervals * properties.admitInterval().toMillis() + 999) / 1000;
                yield new WaitingRoomStatusResponse(eventId, QueueStatus.WAITING, position, waitSeconds, null);
            }
            default -> new WaitingRoomStatusResponse(eventId, place.status(), null, null, null);
        };
    }

    private static WaitingRoomStatusResponse notRequired(Long eventId) {
        return new WaitingRoomStatusResponse(eventId, QueueStatus.NOT_REQUIRED, null, null, null);
    }
}
