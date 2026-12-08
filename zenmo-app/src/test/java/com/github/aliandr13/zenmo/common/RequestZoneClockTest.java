package com.github.aliandr13.zenmo.common;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZoneOffset;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

class RequestZoneClockTest {

    /** 2026-12-08 02:00 UTC = 2026-12-07 21:00 in New York. */
    private static final Instant NOW = Instant.parse("2026-12-08T02:00:00Z");
    private static final ZoneId DEFAULT = ZoneOffset.UTC;

    private final RequestZoneClock clock = new RequestZoneClock(Clock.fixed(NOW, ZoneOffset.UTC), DEFAULT);

    @AfterEach
    void resetRequest() {
        RequestContextHolder.resetRequestAttributes();
    }

    private static void request(String zoneHeader) {
        MockHttpServletRequest request = new MockHttpServletRequest();
        if (zoneHeader != null) {
            request.addHeader(RequestZoneClock.HEADER, zoneHeader);
        }
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(request));
    }

    @Test
    void usesTheRequestZoneForToday() {
        request("America/New_York");

        assertThat(clock.getZone()).isEqualTo(ZoneId.of("America/New_York"));
        assertThat(LocalDate.now(clock)).isEqualTo(LocalDate.of(2026, 12, 7));
    }

    @Test
    void trimsTheHeader() {
        request(" Asia/Tokyo ");

        assertThat(clock.getZone()).isEqualTo(ZoneId.of("Asia/Tokyo"));
    }

    @Test
    void fallsBackToTheDefaultWithoutRequest() {
        assertThat(clock.getZone()).isEqualTo(DEFAULT);
        assertThat(LocalDate.now(clock)).isEqualTo(LocalDate.of(2026, 12, 8));
    }

    @Test
    void fallsBackToTheDefaultWithoutHeader() {
        request(null);

        assertThat(clock.getZone()).isEqualTo(DEFAULT);
    }

    @Test
    void fallsBackToTheDefaultForBlankHeader() {
        request("  ");

        assertThat(clock.getZone()).isEqualTo(DEFAULT);
    }

    @Test
    void fallsBackToTheDefaultForInvalidZone() {
        request("Mars/Olympus");

        assertThat(clock.getZone()).isEqualTo(DEFAULT);
    }

    @Test
    void instantComesFromTheSystemClock() {
        assertThat(clock.instant()).isEqualTo(NOW);
    }

    @Test
    void withZoneFixesTheZone() {
        request("America/New_York");

        Clock tokyo = clock.withZone(ZoneId.of("Asia/Tokyo"));

        assertThat(tokyo.getZone()).isEqualTo(ZoneId.of("Asia/Tokyo"));
        assertThat(tokyo.instant()).isEqualTo(NOW);
    }
}
