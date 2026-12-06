package com.ticketrush.common;

import java.time.Clock;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class ClockConfig {

    /** Injected instead of calling Instant.now() so tests can control time. */
    @Bean
    public Clock clock() {
        return Clock.systemUTC();
    }
}
