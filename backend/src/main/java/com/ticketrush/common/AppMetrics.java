package com.ticketrush.common;

import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import java.util.EnumMap;
import java.util.Locale;
import java.util.Map;
import org.springframework.stereotype.Component;

/**
 * Every business metric in one place. Counters are registered at startup so they read 0 before anything happens.
 * In Prometheus they appear as ticketrush_holds_total{result="acquired"} and so on.
 */
@Component
public class AppMetrics {

    public enum Hold { ACQUIRED, DENIED }

    /** LOST_AFTER_PAYMENT: paid, but the database refused the seats. REPLAYED: a retry answered from storage. */
    public enum Booking { CONFIRMED, LOST_AFTER_PAYMENT, REPLAYED }

    public enum Payment { SUCCEEDED, DECLINED, TIMED_OUT, REFUNDED, REFUND_FAILED }

    public enum Notification { SENT, FAILED, DEAD_LETTERED }

    private final Map<Hold, Counter> holds;
    private final Map<Booking, Counter> bookings;
    private final Map<Payment, Counter> payments;
    private final Map<Notification, Counter> notifications;
    private final Counter rateLimited;
    private final Counter admitted;

    public AppMetrics(MeterRegistry registry) {
        this.holds = counters(registry, "ticketrush.holds", Hold.class);
        this.bookings = counters(registry, "ticketrush.bookings", Booking.class);
        this.payments = counters(registry, "ticketrush.payments", Payment.class);
        this.notifications = counters(registry, "ticketrush.notifications", Notification.class);
        this.rateLimited = registry.counter("ticketrush.ratelimit.rejected");
        this.admitted = registry.counter("ticketrush.waitingroom.admitted");
    }

    private static <E extends Enum<E>> Map<E, Counter> counters(MeterRegistry registry, String name, Class<E> type) {
        Map<E, Counter> counters = new EnumMap<>(type);
        for (E value : type.getEnumConstants()) {
            counters.put(value, registry.counter(name, "result", value.name().toLowerCase(Locale.ROOT)));
        }
        return counters;
    }

    public void hold(Hold result) {
        holds.get(result).increment();
    }

    public void booking(Booking result) {
        bookings.get(result).increment();
    }

    public void payment(Payment result) {
        payments.get(result).increment();
    }

    public void notification(Notification result) {
        notifications.get(result).increment();
    }

    public void rateLimited() {
        rateLimited.increment();
    }

    public void admitted(long users) {
        admitted.increment(users);
    }
}
