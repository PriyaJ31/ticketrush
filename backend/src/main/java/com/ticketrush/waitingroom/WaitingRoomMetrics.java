package com.ticketrush.waitingroom;

import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.binder.MeterBinder;
import org.springframework.stereotype.Component;

/** People currently queueing, over all events, read on every scrape. */
@Component
class WaitingRoomMetrics implements MeterBinder {

    private final WaitingRoomRepository repository;

    WaitingRoomMetrics(WaitingRoomRepository repository) {
        this.repository = repository;
    }

    @Override
    public void bindTo(MeterRegistry registry) {
        Gauge.builder("ticketrush.waitingroom.queued", repository, WaitingRoomRepository::totalQueued)
                .register(registry);
    }
}
