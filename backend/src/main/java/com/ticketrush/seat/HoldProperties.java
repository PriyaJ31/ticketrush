package com.ticketrush.seat;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

/** Bound from {@code app.holds.*}. */
@ConfigurationProperties(prefix = "app.holds")
public record HoldProperties(Duration ttl) {
}
