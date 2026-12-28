package com.github.aliandr13.zenmo.auth;

import java.time.Duration;
import lombok.Getter;

/**
 * Thrown when a login or registration is over its rate limit. The message is the same for every limit, so it doesn't
 * tell whether an email is registered.
 */
@Getter
public class TooManyAttemptsException extends RuntimeException {

    private static final int SECONDS_PER_MINUTE = 60;
    private static final long NANOS_PER_SECOND = 1_000_000_000;

    /** Seconds until the next attempt can work, rounded up. */
    private final long retryAfterSeconds;

    /**
     * Constructor.
     *
     * @param retryAfter time until the next attempt can work
     */
    public TooManyAttemptsException(Duration retryAfter) {
        this(retryAfter.plusNanos(NANOS_PER_SECOND - 1).toSeconds());
    }

    private TooManyAttemptsException(long retryAfterSeconds) {
        super("Too many attempts. Please try again in " + describe(retryAfterSeconds) + ".");
        this.retryAfterSeconds = retryAfterSeconds;
    }

    private static String describe(long seconds) {
        boolean inMinutes = seconds > SECONDS_PER_MINUTE;
        long amount = inMinutes ? Math.ceilDiv(seconds, SECONDS_PER_MINUTE) : seconds;
        return amount + (inMinutes ? " minute" : " second") + (amount == 1 ? "" : "s");
    }
}
