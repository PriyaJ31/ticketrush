package com.ticketrush.payment;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

/** Bound from {@code app.payment.*}. */
@ConfigurationProperties(prefix = "app.payment")
public record PaymentProperties(Duration timeout, Mock mock) {

    /** Behaviour of the mock provider. */
    public record Mock(Duration latency, Outcome defaultOutcome) {
    }

    public enum Outcome {
        SUCCESS,
        DECLINE,
        TIMEOUT
    }
}
