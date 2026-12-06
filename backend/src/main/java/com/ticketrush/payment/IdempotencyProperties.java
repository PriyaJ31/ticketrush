package com.ticketrush.payment;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

/** Bound from {@code app.idempotency.*}. */
@ConfigurationProperties(prefix = "app.idempotency")
public record IdempotencyProperties(Duration inProgressTimeout) {
}
