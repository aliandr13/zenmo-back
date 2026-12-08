package com.github.aliandr13.zenmo.common;

import java.time.Clock;
import java.time.ZoneId;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Provides the {@link Clock} that services use for "today" (e.g. statement status), so tests can fix the date.
 */
@Configuration
public class ClockConfig {

    /**
     * The system clock in the caller's time zone ({@link RequestZoneClock}); {@code zenmo.default-time-zone}
     * (empty = the server's zone) applies when the request doesn't send one, e.g. the iOS app.
     */
    @Bean
    public Clock clock(@Value("${zenmo.default-time-zone:}") String defaultZone) {
        ZoneId zone = defaultZone.isBlank() ? ZoneId.systemDefault() : ZoneId.of(defaultZone.trim());
        return new RequestZoneClock(Clock.systemUTC(), zone);
    }
}
