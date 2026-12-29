package com.github.aliandr13.zenmo.email;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class EmailOutboxTest {

    private static final Instant NOW = Instant.parse("2027-01-10T12:00:00Z");
    private static final UUID USER_ID = UUID.randomUUID();

    private final EmailOutboxRepository repository = mock(EmailOutboxRepository.class);

    @Test
    void queuesTheEmailWithJsonParams() {
        outbox(true).enqueue(USER_ID, EmailType.TEST, Map.of("month", "2026-12"), "key");

        verify(repository).insert(any(UUID.class), eq(USER_ID), eq(EmailType.TEST), eq("{\"month\":\"2026-12\"}"),
                eq("key"), eq(NOW));
    }

    @Test
    void queuesNothingWhileDisabled() {
        outbox(false).enqueue(USER_ID, EmailType.TEST, Map.of(), null);

        verifyNoInteractions(repository);
    }

    @Test
    void skipsPendingEmailsAlsoWhileDisabled() {
        outbox(false).skipPending(USER_ID, EmailType.TEST);

        verify(repository).skipPending(USER_ID, EmailType.TEST);
    }

    @Test
    void waitsUntilTheOldestCountedEmailLeavesTheWindow() {
        when(repository.findNthNewestCreatedAt(EmailType.TEST, 50))
                .thenReturn(Optional.empty())
                .thenReturn(Optional.of(NOW.minus(Duration.ofHours(24))))
                .thenReturn(Optional.of(NOW.minus(Duration.ofHours(23))));

        assertThat(waitForLimit()).as("fewer emails").isZero();
        assertThat(waitForLimit()).as("just left the window").isZero();
        assertThat(waitForLimit()).isEqualTo(Duration.ofHours(1));
    }

    private Duration waitForLimit() {
        return outbox(true).waitForLimit(EmailType.TEST, 50, Duration.ofDays(1));
    }

    private EmailOutbox outbox(boolean enabled) {
        EmailProperties properties = new EmailProperties(enabled, "Zenmo <no-reply@example.com>", Duration.ofSeconds(10));
        return new EmailOutbox(repository, properties, JsonMapper.shared(), Clock.fixed(NOW, ZoneOffset.UTC));
    }
}
