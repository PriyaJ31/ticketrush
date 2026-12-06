package com.ticketrush.notification;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

/** Bound from {@code app.messaging.*}. */
@ConfigurationProperties(prefix = "app.messaging")
public record MessagingProperties(boolean schedulingEnabled, Duration pollInterval, int batchSize,
                                  Duration retryAfter, int maxDeliveries) {
}
