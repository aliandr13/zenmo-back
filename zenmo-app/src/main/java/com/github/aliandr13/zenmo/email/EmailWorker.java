package com.github.aliandr13.zenmo.email;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;
import java.util.stream.Collectors;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

/**
 * Sends the queued emails. No DB transaction is open while an email is rendered and sent: claiming it and recording
 * the result are separate statements. If the API stops in between, the email is due again after {@link #LEASE}, so in
 * rare cases it is sent twice.
 */
@Slf4j
@Service
public class EmailWorker {

    /**
     * Pause after each failed attempt; one more failure after the last pause gives up. In total about 33 hours, longer
     * than Resend's daily limit lasts (reset at midnight UTC).
     */
    static final List<Duration> RETRY_DELAYS = List.of(
            Duration.ofMinutes(1),
            Duration.ofMinutes(5),
            Duration.ofMinutes(30),
            Duration.ofHours(2),
            Duration.ofHours(6),
            Duration.ofHours(12),
            Duration.ofHours(12));
    static final int MAX_ATTEMPTS = RETRY_DELAYS.size() + 1;
    /** Longer than one attempt can take with the SMTP timeouts. */
    static final Duration LEASE = Duration.ofMinutes(5);
    /**
     * Older emails are given up instead of sent, e.g. when email is turned on again after weeks. Longer than all the
     * retries take.
     */
    static final Duration MAX_AGE = Duration.ofDays(2);
    static final int MAX_EMAILS_PER_RUN = 50;
    static final int MAX_ERROR_LENGTH = 500;

    private static final TypeReference<Map<String, String>> PARAMS_TYPE = new TypeReference<>() {
    };

    private final EmailOutboxRepository repository;
    private final EmailSender sender;
    private final JsonMapper jsonMapper;
    private final Clock clock;
    private final Map<String, EmailRenderer> renderers;

    /**
     * Constructor.
     */
    public EmailWorker(EmailOutboxRepository repository, EmailSender sender, JsonMapper jsonMapper,
                       Clock clock, List<EmailRenderer> renderers) {
        this.repository = repository;
        this.sender = sender;
        this.jsonMapper = jsonMapper;
        this.clock = clock;
        this.renderers = renderers.stream()
                .collect(Collectors.toMap(renderer -> renderer.type().name(), Function.identity()));
    }

    /**
     * Sends the emails that are due, at most {@link #MAX_EMAILS_PER_RUN}.
     */
    public void sendDueEmails() {
        Instant start = clock.instant();
        int expired = repository.failExpired(start, start.minus(MAX_AGE));
        if (expired > 0) {
            log.error("Gave up on {} emails: older than {}", expired, MAX_AGE);
        }
        int exhausted = repository.failExhausted(start, MAX_ATTEMPTS);
        if (exhausted > 0) {
            log.error("Gave up on {} emails: interrupted during the last attempt", exhausted);
        }
        for (int i = 0; i < MAX_EMAILS_PER_RUN; i++) {
            Instant now = clock.instant();
            Optional<OutboxEmail> email = repository.claimNext(now, now.plus(LEASE), MAX_ATTEMPTS);
            if (email.isEmpty()) {
                return;
            }
            process(email.get());
        }
    }

    private void process(OutboxEmail email) {
        boolean sent;
        try {
            sent = send(email);
        } catch (Exception e) {
            handleFailure(email, e);
            return;
        }
        if (!sent) {
            repository.markSkipped(email);
            log.info("Skipped {} email {}: not needed any more", email.type(), email.id());
            return;
        }
        repository.markSent(email.id(), clock.instant());
        log.info("Sent {} email {} to user {}", email.type(), email.id(), email.user().getId());
    }

    /** Returns false when there is nothing to send any more. */
    private boolean send(OutboxEmail email) {
        EmailRenderer renderer = renderers.get(email.type());
        if (renderer == null) {
            throw new IllegalStateException("No renderer for email type " + email.type());
        }
        Map<String, String> params = jsonMapper.readValue(email.params(), PARAMS_TYPE);
        Optional<EmailContent> content = renderer.render(email.user(), params);
        content.ifPresent(c -> sender.send(email.user().getEmail(), c));
        return content.isPresent();
    }

    private void handleFailure(OutboxEmail email, Exception e) {
        String message = e.toString();
        String error = message.substring(0, Math.min(message.length(), MAX_ERROR_LENGTH));
        if (email.attempts() >= MAX_ATTEMPTS) {
            repository.markFailed(email, error);
            log.error("Gave up on {} email {} after {} attempts", email.type(), email.id(), email.attempts(), e);
            return;
        }
        Duration delay = RETRY_DELAYS.get(email.attempts() - 1);
        repository.scheduleRetry(email, clock.instant().plus(delay), error);
        log.warn("Attempt {} of {} email {} failed, next in {}: {}",
                email.attempts(), email.type(), email.id(), delay, error);
    }
}
