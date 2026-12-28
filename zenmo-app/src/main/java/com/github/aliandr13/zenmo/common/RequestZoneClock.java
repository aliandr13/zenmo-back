package com.github.aliandr13.zenmo.common;

import jakarta.servlet.http.HttpServletRequest;
import java.time.Clock;
import java.time.DateTimeException;
import java.time.Instant;
import java.time.ZoneId;
import java.util.Optional;
import org.springframework.web.context.request.RequestAttributes;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

/**
 * The system clock in the caller's time zone, so "today" (statement status, the latest closing date, closing dates
 * "in the future") is the user's date, not the server's (UTC in Docker). The zone comes from the {@value #HEADER}
 * request header (an IANA ID such as {@code America/New_York}, sent by the web UI); without a request, or with a
 * missing or invalid header, it is the configured default.
 *
 * <p>The header is trusted as sent: a client can move its own "today" by up to a day. That only affects the caller's
 * own statements (status, the latest closing date), so it is accepted rather than validated against anything.
 */
public final class RequestZoneClock extends Clock {

    /** Request header with the caller's IANA time zone. */
    public static final String HEADER = "X-Time-Zone";

    private final Clock system;
    private final ZoneId defaultZone;

    /**
     * Constructor.
     *
     * @param system      the source of the current instant
     * @param defaultZone the zone used when the request doesn't name a valid one
     */
    public RequestZoneClock(Clock system, ZoneId defaultZone) {
        this.system = system;
        this.defaultZone = defaultZone;
    }

    @Override
    public ZoneId getZone() {
        return requestZone().orElse(defaultZone);
    }

    /**
     * The zone the current request names; empty without a request or with a missing or invalid header.
     */
    public static Optional<ZoneId> requestZone() {
        RequestAttributes attributes = RequestContextHolder.getRequestAttributes();
        if (!(attributes instanceof ServletRequestAttributes servlet)) {
            return Optional.empty();
        }
        return parse(servlet.getRequest());
    }

    private static Optional<ZoneId> parse(HttpServletRequest request) {
        String zone = request.getHeader(HEADER);
        if (zone == null || zone.isBlank()) {
            return Optional.empty();
        }
        try {
            return Optional.of(ZoneId.of(zone.trim()));
        } catch (DateTimeException e) {
            return Optional.empty();
        }
    }

    @Override
    public Clock withZone(ZoneId zone) {
        return system.withZone(zone);
    }

    @Override
    public Instant instant() {
        return system.instant();
    }
}
