package com.ticketrush.notification;

import java.time.Clock;
import java.time.Instant;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.json.JsonMapper;

/** Records events to be published later. The write side of the transactional outbox. */
@Service
public class OutboxService {

    public static final String BOOKING = "BOOKING";
    public static final String BOOKING_CONFIRMED = "BOOKING_CONFIRMED";

    private final OutboxStore store;
    private final JsonMapper jsonMapper;
    private final Clock clock;

    public OutboxService(OutboxStore store, JsonMapper jsonMapper, Clock clock) {
        this.store = store;
        this.jsonMapper = jsonMapper;
        this.clock = clock;
    }

    /**
     * MANDATORY: must be called inside the transaction that makes the change being announced. That is the whole
     * point of the pattern, so calling it without one is an error rather than a silent non-atomic write.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void record(String aggregateType, Long aggregateId, String eventType, Object payload) {
        store.insert(aggregateType, aggregateId, eventType, jsonMapper.writeValueAsString(payload),
                Instant.now(clock));
    }
}
