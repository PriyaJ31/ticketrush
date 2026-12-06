package com.ticketrush.common;

import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;

/** Always on, so a TaskScheduler exists for WebSocket heartbeats even when the messaging ticker is switched off. */
@Configuration
@EnableScheduling
public class SchedulingConfig {
}
