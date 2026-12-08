package com.ticketrush.waitingroom;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import java.time.Duration;
import org.hibernate.validator.constraints.time.DurationMin;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

/**
 * Bound from {@code app.waiting-room.*}. At most {@code admitBatch} users per event are admitted every
 * {@code admitInterval}; an admitted user may hold seats for {@code admissionTtl}.
 */
@Validated
@ConfigurationProperties(prefix = "app.waiting-room")
public record WaitingRoomProperties(
        boolean enabled,
        boolean schedulingEnabled,
        @Min(1) @Max(1000) int admitBatch,
        @NotNull @DurationMin(millis = 1) Duration admitInterval,
        @NotNull @DurationMin(millis = 1) Duration admissionTtl,
        @NotNull @DurationMin(millis = 1) Duration pollInterval) {
}
