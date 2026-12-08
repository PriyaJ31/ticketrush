package com.ticketrush.notification;

import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.binder.MeterBinder;
import org.springframework.stereotype.Component;

/** Outbox backlog, read on every scrape. A value that keeps growing means the publisher is stuck or too slow. */
@Component
class OutboxMetrics implements MeterBinder {

    private final OutboxStore store;

    OutboxMetrics(OutboxStore store) {
        this.store = store;
    }

    @Override
    public void bindTo(MeterRegistry registry) {
        Gauge.builder("ticketrush.outbox.pending", store, OutboxStore::countUnpublished).register(registry);
    }
}
