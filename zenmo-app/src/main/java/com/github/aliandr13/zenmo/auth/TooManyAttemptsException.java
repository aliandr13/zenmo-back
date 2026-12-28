package com.github.aliandr13.zenmo.auth;

import java.time.Duration;
import lombok.Getter;

/**
 * Thrown when a login, registration or email confirmation is over its rate limit. The message is the same for every
 * limit, so it doesn't tell whether an email is registered.
 */
@Getter
public class TooManyAttemptsException extends RuntimeException {

    private static final int SECONDS_PER_MINUTE = 60;
    private static final int SECONDS_PER_HOUR = 3600;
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
        if (seconds > SECONDS_PER_HOUR) {
            return count(Math.ceilDiv(seconds, SECONDS_PER_HOUR), "hour");
        }
        if (seconds > SECONDS_PER_MINUTE) {
            return count(Math.ceilDiv(seconds, SECONDS_PER_MINUTE), "minute");
        }
        return count(seconds, "second");
    }

    private static String count(long amount, String unit) {
        return amount + " " + unit + (amount == 1 ? "" : "s");
    }
}
