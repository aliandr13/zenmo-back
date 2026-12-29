package com.github.aliandr13.zenmo.email;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

/**
 * Repository for queued emails.
 */
public interface EmailOutboxRepository {

    /**
     * Queues an email that is due at {@code now}.
     *
     * @param params    JSON object
     * @param dedupeKey optional; nothing is queued when a row already has this key
     * @return whether a row was added
     */
    boolean insert(UUID id, UUID userId, EmailType type, String params, String dedupeKey, Instant now);

    /**
     * Finds when the {@code n}th newest email of a type was queued (1 = the newest), in any status.
     */
    Optional<Instant> findNthNewestCreatedAt(EmailType type, int n);

    /**
     * Takes the longest-due email that has attempts left: counts the attempt and moves the next one to
     * {@code leaseUntil}, so nobody else takes it meanwhile. The recipient is read in the same statement. Rows another
     * worker is claiming are skipped.
     */
    Optional<OutboxEmail> claimNext(Instant now, Instant leaseUntil, int maxAttempts);

    /**
     * Marks an email as sent.
     */
    void markSent(UUID id, Instant sentAt);

    /**
     * Closes an email that isn't needed any more. Does nothing if the email was claimed again since.
     */
    void markSkipped(OutboxEmail email);

    /**
     * Closes a user's emails of one type that aren't sent yet, including those waiting for a retry.
     */
    void skipPending(UUID userId, EmailType type);

    /**
     * Schedules the next attempt after a failure. Does nothing if the email was claimed again since.
     */
    void scheduleRetry(OutboxEmail email, Instant nextAttemptAt, String error);

    /**
     * Gives up on an email after a failure. Does nothing if the email was claimed again since.
     */
    void markFailed(OutboxEmail email, String error);

    /**
     * Gives up on due emails queued before {@code createdBefore}. An email being sent isn't due, so it is left alone.
     *
     * @return number of emails
     */
    int failExpired(Instant now, Instant createdBefore);

    /**
     * Gives up on due emails without attempts left: the API stopped during their last attempt.
     *
     * @return number of emails
     */
    int failExhausted(Instant now, int maxAttempts);
}
