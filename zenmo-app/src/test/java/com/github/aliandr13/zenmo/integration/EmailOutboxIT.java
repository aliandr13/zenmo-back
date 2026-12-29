package com.github.aliandr13.zenmo.integration;

import com.github.aliandr13.zenmo.email.EmailOutbox;
import com.github.aliandr13.zenmo.email.EmailOutboxRepository;
import com.github.aliandr13.zenmo.email.EmailType;
import com.github.aliandr13.zenmo.email.EmailWorker;
import com.github.aliandr13.zenmo.email.OutboxEmail;
import com.github.aliandr13.zenmo.support.MailpitTestcontainer;
import com.github.aliandr13.zenmo.support.PostgresTestcontainer;
import com.github.aliandr13.zenmo.user.AppUser;
import com.github.aliandr13.zenmo.user.AppUserRepository;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executors;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.context.ImportTestcontainers;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mail.javamail.JavaMailSenderImpl;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.IllegalTransactionStateException;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.within;

/**
 * Queued emails (#77) reach a real SMTP server (Mailpit). The schedule doesn't fire during the test (1 h interval);
 * the tests run the worker themselves.
 */
@SpringBootTest(properties = {"zenmo.mail.enabled=true", "zenmo.mail.poll-interval=1h"})
@ImportTestcontainers(PostgresTestcontainer.class)
class EmailOutboxIT {

    private static final int CLOSED_PORT = 1;

    @Autowired
    private EmailOutbox outbox;

    @Autowired
    private EmailOutboxRepository repository;

    @Autowired
    private EmailWorker worker;

    @Autowired
    private AppUserRepository users;

    @Autowired
    private JavaMailSenderImpl mailSender;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private TransactionTemplate transaction;

    private AppUser user;

    @DynamicPropertySource
    static void mailServer(DynamicPropertyRegistry registry) {
        MailpitTestcontainer.register(registry);
    }

    @BeforeEach
    void createUser() {
        user = new AppUser(UUID.randomUUID(), "mail-" + UUID.randomUUID() + "@example.com", "x", Instant.now(), null,
                "America/Chicago");
        users.save(user);
    }

    @AfterEach
    void deleteUserWithEmails() {
        jdbc.update("DELETE FROM app_user WHERE id = ?", user.getId());
    }

    @Test
    void queuedEmailIsDeliveredOnce() {
        enqueue(null);

        worker.sendDueEmails();
        worker.sendDueEmails();

        JsonNode received = received();
        assertThat(received.get("messages_count").asInt()).isEqualTo(1);
        JsonNode message = received.get("messages").get(0);
        assertThat(message.get("Subject").asString()).isEqualTo("Zenmo test email");
        assertThat(message.get("From").get("Name").asString()).isEqualTo("Zenmo");
        assertThat(message.get("From").get("Address").asString()).isEqualTo("no-reply@zenmo.fyi");
        assertThat(message.get("Snippet").asString()).contains("Zenmo can send email");
        assertThat(count("status = 'SENT' AND attempts = 1 AND sent_at IS NOT NULL")).isEqualTo(1);
    }

    @Test
    void emailIsDeliveredAfterTheMailServerIsBack() {
        enqueue(null);
        int port = mailSender.getPort();
        mailSender.setPort(CLOSED_PORT);
        try {
            worker.sendDueEmails();
        } finally {
            mailSender.setPort(port);
        }
        assertThat(count("status = 'PENDING' AND attempts = 1 AND last_error IS NOT NULL AND next_attempt_at > now()"))
                .isEqualTo(1);

        worker.sendDueEmails(); // not due yet
        assertThat(received().get("messages_count").asInt()).isZero();

        makeDue();
        worker.sendDueEmails();
        assertThat(received().get("messages_count").asInt()).isEqualTo(1);
        assertThat(count("status = 'SENT' AND attempts = 2 AND last_error IS NULL")).isEqualTo(1);
    }

    @Test
    void rolledBackTransactionQueuesNothing() {
        transaction.executeWithoutResult(status -> {
            outbox.enqueue(user.getId(), EmailType.TEST, Map.of(), null);
            status.setRollbackOnly();
        });

        assertThat(count("TRUE")).isZero();
        assertThatThrownBy(() -> outbox.enqueue(user.getId(), EmailType.TEST, Map.of(), null))
                .isInstanceOf(IllegalTransactionStateException.class);
    }

    @Test
    void sameDedupeKeyIsQueuedOnce() {
        String key = "test:" + user.getId();
        enqueue(key);
        enqueue(key);

        assertThat(count("TRUE")).isEqualTo(1);
    }

    @Test
    void emailBeingClaimedIsSkippedByAnotherWorker() {
        enqueue(null);

        Optional<OutboxEmail> second = transaction.execute(status -> {
            assertThat(claim(8)).isPresent();
            // The first claim isn't committed yet: another connection skips the locked row instead of waiting.
            return inAnotherThread();
        });

        assertThat(second).isEmpty();
        assertThat(claim(8)).as("claimed until the lease ends").isEmpty();
        makeDue();
        assertThat(claim(8)).as("due again after a crash").get().extracting(OutboxEmail::attempts).isEqualTo(2);
    }

    @Test
    void lateResultOfAnOldAttemptIsIgnored() {
        enqueue(null);
        OutboxEmail first = claim(8).orElseThrow();
        makeDue();
        claim(8).orElseThrow();

        repository.markFailed(first, "late");
        repository.scheduleRetry(first, Instant.now(), "late");
        repository.markSkipped(first);

        assertThat(count("status = 'PENDING' AND attempts = 2 AND last_error IS NULL")).isEqualTo(1);
    }

    @Test
    void skippedEmailIsNotRetriedWhenItsAttemptFails() {
        enqueue(null);
        OutboxEmail beingSent = claim(8).orElseThrow();
        transaction.executeWithoutResult(status -> outbox.skipPending(user.getId(), EmailType.VERIFY_EMAIL));
        assertThat(count("status = 'PENDING'")).as("other type").isEqualTo(1);

        transaction.executeWithoutResult(status -> outbox.skipPending(user.getId(), EmailType.TEST));
        repository.scheduleRetry(beingSent, Instant.now(), "mail server is down");

        assertThat(count("status = 'SKIPPED' AND last_error IS NULL")).isEqualTo(1);
        assertThat(claim(8)).isEmpty();
    }

    @Test
    void emailInterruptedInItsLastAttemptIsFailed() {
        enqueue(null);
        claim(1).orElseThrow();
        assertThat(repository.failExhausted(Instant.now(), 1)).as("still being sent").isZero();
        makeDue();

        assertThat(claim(1)).isEmpty();
        assertThat(repository.failExhausted(Instant.now(), 1)).isEqualTo(1);
        assertThat(count("status = 'FAILED'")).isEqualTo(1);
    }

    @Test
    void claimReadsTheRecipient() {
        enqueue(null);

        AppUser recipient = claim(8).orElseThrow().user();

        assertThat(recipient.getId()).isEqualTo(user.getId());
        assertThat(recipient.getEmail()).isEqualTo(user.getEmail());
        assertThat(recipient.getPasswordHash()).isEqualTo("x");
        assertThat(recipient.getTimeZone()).isEqualTo("America/Chicago");
        assertThat(recipient.getEmailVerifiedAt()).isNull();
        assertThat(recipient.getCreatedAt()).isCloseTo(user.getCreatedAt(), within(1, ChronoUnit.MILLIS));
    }

    @Test
    void oldEmailIsFailedInsteadOfSent() {
        enqueue(null);
        jdbc.update("UPDATE email_outbox SET created_at = now() - INTERVAL '49 hours' WHERE user_id = ?",
                user.getId());

        worker.sendDueEmails();

        assertThat(received().get("messages_count").asInt()).isZero();
        assertThat(count("status = 'FAILED' AND attempts = 0 AND last_error = 'Too old to send'")).isEqualTo(1);
    }

    @Test
    void oldEmailBeingSentIsNotExpired() {
        enqueue(null);
        claim(8).orElseThrow();
        Instant now = Instant.now();

        repository.failExpired(now, now.plusSeconds(60));

        assertThat(count("status = 'PENDING'")).isEqualTo(1);
    }

    private Optional<OutboxEmail> inAnotherThread() {
        try (var executor = Executors.newSingleThreadExecutor()) {
            return executor.submit(() -> claim(8)).get();
        } catch (InterruptedException | ExecutionException e) {
            throw new IllegalStateException(e);
        }
    }

    private void enqueue(String dedupeKey) {
        transaction.executeWithoutResult(
                status -> outbox.enqueue(user.getId(), EmailType.TEST, Map.of(), dedupeKey));
    }

    private Optional<OutboxEmail> claim(int maxAttempts) {
        Instant now = Instant.now();
        return repository.claimNext(now, now.plus(Duration.ofMinutes(5)), maxAttempts);
    }

    private void makeDue() {
        jdbc.update("UPDATE email_outbox SET next_attempt_at = now() - INTERVAL '1 second' WHERE user_id = ?",
                user.getId());
    }

    private int count(String condition) {
        return jdbc.queryForObject("SELECT count(*) FROM email_outbox WHERE user_id = ? AND " + condition,
                Integer.class, user.getId());
    }

    private JsonNode received() {
        return MailpitTestcontainer.received(user.getEmail());
    }
}
