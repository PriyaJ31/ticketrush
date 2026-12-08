package com.ticketrush.common;

import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Positive;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

/**
 * Bound from {@code app.rate-limit.*}. A user may burst up to {@code capacity} requests, then is limited to
 * {@code refillPerSecond} requests per second.
 */
@Validated
@ConfigurationProperties(prefix = "app.rate-limit")
public record RateLimitProperties(boolean enabled, @Min(1) int capacity, @Positive double refillPerSecond) {
}
