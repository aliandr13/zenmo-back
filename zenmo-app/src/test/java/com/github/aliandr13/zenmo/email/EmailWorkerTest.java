package com.github.aliandr13.zenmo.email;

import com.github.aliandr13.zenmo.user.AppUser;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.mail.MailSendException;
import tools.jackson.databind.json.JsonMapper;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class EmailWorkerTest {

    private static final Instant NOW = Instant.parse("2027-01-10T12:00:00Z");
    private static final EmailContent CONTENT = new EmailContent("Subject", "Text", "<p>Text</p>");
    private static final AppUser USER = new AppUser(UUID.randomUUID(), "user@example.com", "hash", NOW, null, null);

    private final EmailOutboxRepository repository = mock(EmailOutboxRepository.class);
    private final EmailSender sender = mock(EmailSender.class);
    private final EmailRenderer renderer = mock(EmailRenderer.class);
    private EmailWorker worker;

    @BeforeEach
    void setUp() {
        when(renderer.type()).thenReturn(EmailType.TEST);
        when(renderer.render(USER, Map.of("a", "b"))).thenReturn(Optional.of(CONTENT));
        worker = new EmailWorker(repository, sender, JsonMapper.shared(), Clock.fixed(NOW, ZoneOffset.UTC),
                List.of(renderer));
    }

    @Test
    void sendsEveryDueEmailAndMarksItSent() {
        OutboxEmail first = email("TEST", 1);
        OutboxEmail second = email("TEST", 3);
        claim(first, second);

        worker.sendDueEmails();

        verify(sender, times(2)).send("user@example.com", CONTENT);
        verify(repository).markSent(first.id(), NOW);
        verify(repository).markSent(second.id(), NOW);
        verify(repository).failExhausted(NOW, 8);
        verify(repository, times(3)).claimNext(NOW, NOW.plus(Duration.ofMinutes(5)), 8);
    }

    @Test
    void stopsAfterTheMaximumPerRun() {
        when(repository.claimNext(any(), any(), anyInt())).thenAnswer(call -> Optional.of(email("TEST", 1)));

        worker.sendDueEmails();

        verify(sender, times(EmailWorker.MAX_EMAILS_PER_RUN)).send(any(), any());
    }

    @ParameterizedTest
    @CsvSource({"1, PT1M", "2, PT5M", "3, PT30M", "4, PT2H", "5, PT6H", "6, PT12H", "7, PT12H"})
    void failedAttemptIsRetriedLater(int attempt, Duration delay) {
        OutboxEmail email = email("TEST", attempt);
        claim(email);
        doThrow(new MailSendException("SMTP down")).when(sender).send(any(), any());

        worker.sendDueEmails();

        verify(repository).scheduleRetry(eq(email), eq(NOW.plus(delay)), contains("SMTP down"));
        verify(repository, never()).markSent(any(), any());
        verify(repository, never()).markFailed(any(), any());
    }

    @Test
    void givesUpAfterTheLastAttempt() {
        OutboxEmail email = email("TEST", 8);
        claim(email);
        doThrow(new MailSendException("x".repeat(1000))).when(sender).send(any(), any());

        worker.sendDueEmails();

        ArgumentCaptor<String> error = ArgumentCaptor.forClass(String.class);
        verify(repository).markFailed(eq(email), error.capture());
        assertThat(error.getValue()).hasSize(EmailWorker.MAX_ERROR_LENGTH);
        verify(repository, never()).scheduleRetry(any(), any(), any());
    }

    @Test
    void unreadableEmailsAreRetriedAndDoNotBlockTheNextOne() {
        OutboxEmail unknown = email("FROM_A_NEWER_VERSION", 1);
        OutboxEmail badParams = new OutboxEmail(UUID.randomUUID(), USER, "TEST", "{\"a\":[1]}", 1);
        OutboxEmail good = email("TEST", 1);
        claim(unknown, badParams, good);

        worker.sendDueEmails();

        verify(repository).scheduleRetry(eq(unknown), any(), contains("FROM_A_NEWER_VERSION"));
        verify(repository).scheduleRetry(eq(badParams), any(), any());
        verify(repository).markSent(good.id(), NOW);
    }

    @Test
    void rendererFailureIsRetried() {
        OutboxEmail email = email("TEST", 1);
        claim(email);
        when(renderer.render(any(), any())).thenThrow(new IllegalArgumentException("bad month"));

        worker.sendDueEmails();

        verify(repository).scheduleRetry(eq(email), any(), contains("bad month"));
        verifyNoInteractions(sender);
    }

    @Test
    void emailThatIsNotNeededAnyMoreIsClosedWithoutSending() {
        OutboxEmail email = email("TEST", 2);
        claim(email);
        when(renderer.render(any(), any())).thenReturn(Optional.empty());

        worker.sendDueEmails();

        verify(repository).markSkipped(email);
        verify(repository, never()).markSent(any(), any());
        verify(repository, never()).scheduleRetry(any(), any(), any());
        verifyNoInteractions(sender);
    }

    @Test
    void givesUpOnOldEmailsBeforeClaiming() {
        when(repository.claimNext(any(), any(), anyInt())).thenReturn(Optional.empty());

        worker.sendDueEmails();

        InOrder order = inOrder(repository);
        order.verify(repository).failExpired(NOW, NOW.minus(Duration.ofDays(2)));
        order.verify(repository).claimNext(any(), any(), anyInt());
    }

    @Test
    void retriesEndBeforeAnEmailIsTooOld() {
        Duration retries = EmailWorker.RETRY_DELAYS.stream().reduce(Duration.ZERO, Duration::plus);

        assertThat(EmailWorker.MAX_AGE).isGreaterThan(retries);
    }

    @Test
    void databaseErrorAfterSendingIsNotASendFailure() {
        OutboxEmail email = email("TEST", 8);
        claim(email);
        doThrow(new DataAccessResourceFailureException("DB down")).when(repository).markSent(any(), any());

        assertThatThrownBy(worker::sendDueEmails).isInstanceOf(DataAccessResourceFailureException.class);

        verify(repository, never()).markFailed(any(), any());
    }

    private void claim(OutboxEmail... emails) {
        var stubbing = when(repository.claimNext(any(), any(), anyInt()));
        for (OutboxEmail email : emails) {
            stubbing = stubbing.thenReturn(Optional.of(email));
        }
        stubbing.thenReturn(Optional.empty());
    }

    private static OutboxEmail email(String type, int attempts) {
        return new OutboxEmail(UUID.randomUUID(), USER, type, "{\"a\":\"b\"}", attempts);
    }
}
