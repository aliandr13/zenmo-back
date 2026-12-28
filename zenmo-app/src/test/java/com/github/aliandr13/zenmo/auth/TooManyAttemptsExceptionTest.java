package com.github.aliandr13.zenmo.auth;

import java.time.Duration;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import static org.assertj.core.api.Assertions.assertThat;

class TooManyAttemptsExceptionTest {

    @ParameterizedTest
    @CsvSource({
        "PT0.000000001S, 1, 1 second",
        "PT1S, 1, 1 second",
        "PT1.001S, 2, 2 seconds",
        "PT60S, 60, 60 seconds",
        "PT61S, 61, 2 minutes",
        "PT15M, 900, 15 minutes",
        "PT1H, 3600, 60 minutes",
        "PT1H1S, 3601, 2 hours",
        "PT24H, 86400, 24 hours"
    })
    void roundsUp(Duration retryAfter, long seconds, String text) {
        TooManyAttemptsException ex = new TooManyAttemptsException(retryAfter);

        assertThat(ex.getRetryAfterSeconds()).isEqualTo(seconds);
        assertThat(ex).hasMessage("Too many attempts. Please try again in " + text + ".");
    }
}
