package com.github.aliandr13.zenmo.common;

import java.time.Clock;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Provides the {@link Clock} that services use for "today" (e.g. statement status), so tests can fix the date.
 */
@Configuration
public class ClockConfig {

    /**
     * The system clock in the server's default time zone.
     */
    @Bean
    public Clock clock() {
        return Clock.systemDefaultZone();
    }
}
