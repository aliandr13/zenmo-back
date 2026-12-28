package com.github.aliandr13.zenmo.auth;

import java.time.Duration;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.assertThat;

class AttemptLimiterTest {

    private final AtomicLong now = new AtomicLong(1_000);
    private final AttemptLimiter limiter = new AttemptLimiter(2, Duration.ofSeconds(60), now::get);

    @Test
    void refusesOverTheLimitWithTheTimeLeft() {
        assertThat(limiter.tryAcquire("a")).isZero();
        advance(10);
        assertThat(limiter.tryAcquire("a")).isZero();
        advance(10);

        assertThat(limiter.tryAcquire("a")).isEqualTo(Duration.ofSeconds(40));
    }

    @Test
    void countsKeysSeparately() {
        limiter.tryAcquire("a");
        limiter.tryAcquire("a");

        assertThat(limiter.tryAcquire("b")).isZero();
    }

    @Test
    void allowsAgainAfterTheWindowEvenWhenRefusedMeanwhile() {
        limiter.tryAcquire("a");
        limiter.tryAcquire("a");
        advance(59);
        assertThat(limiter.tryAcquire("a")).isEqualTo(Duration.ofSeconds(1));
        advance(1);

        assertThat(limiter.tryAcquire("a")).isZero();
        assertThat(limiter.tryAcquire("a")).isZero();
        assertThat(limiter.tryAcquire("a")).isEqualTo(Duration.ofSeconds(60));
    }

    @Test
    void releaseGivesBackOneAttempt() {
        limiter.tryAcquire("a");
        limiter.tryAcquire("a");
        limiter.tryAcquire("a");
        limiter.release("a");

        assertThat(limiter.tryAcquire("a")).isZero();
        assertThat(limiter.tryAcquire("a")).isPositive();
    }

    @Test
    void releaseOfTheOnlyAttemptOrOfAnUnknownKeyLeavesNoCount() {
        limiter.release("a");
        limiter.tryAcquire("a");
        limiter.release("a");

        assertThat(limiter.tryAcquire("a")).isZero();
        assertThat(limiter.tryAcquire("a")).isZero();
        assertThat(limiter.tryAcquire("a")).isPositive();
    }

    @Test
    void resetForgetsAllAttempts() {
        limiter.tryAcquire("a");
        limiter.tryAcquire("a");
        limiter.reset("a");

        assertThat(limiter.tryAcquire("a")).isZero();
        assertThat(limiter.tryAcquire("a")).isZero();
    }

    @Test
    void parallelAttemptsDoNotExceedTheLimit() {
        AttemptLimiter ten = new AttemptLimiter(10, Duration.ofSeconds(60), now::get);
        AtomicInteger allowed = new AtomicInteger();

        IntStream.range(0, 1_000).parallel().forEach(i -> {
            if (ten.tryAcquire("a").isZero()) {
                allowed.incrementAndGet();
            }
        });

        assertThat(allowed).hasValue(10);
    }

    private void advance(long seconds) {
        now.addAndGet(Duration.ofSeconds(seconds).toNanos());
    }
}
