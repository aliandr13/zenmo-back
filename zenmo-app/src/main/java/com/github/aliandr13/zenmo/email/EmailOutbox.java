package com.github.aliandr13.zenmo.email;

import com.github.aliandr13.zenmo.utils.UuidUtils;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.json.JsonMapper;

/**
 * Queues emails; {@link EmailWorker} sends them.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class EmailOutbox {

    private final EmailOutboxRepository repository;
    private final EmailProperties properties;
    private final JsonMapper jsonMapper;
    private final Clock clock;

    /**
     * Queues an email in the caller's transaction (required), so it is sent only if the change it is about is
     * committed. Skipped while email is disabled: turning it on later must not send old emails.
     *
     * @param params    parameters for the type's {@link EmailRenderer}; never a raw token
     * @param dedupeKey the email is queued only once per key; {@code null} = always queued
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void enqueue(UUID userId, EmailType type, Map<String, String> params, String dedupeKey) {
        if (!properties.enabled()) {
            log.info("Email is disabled, {} email skipped", type);
            return;
        }
        boolean added = repository.insert(UuidUtils.uuidV7(), userId, type, jsonMapper.writeValueAsString(params),
                dedupeKey, clock.instant());
        if (!added) {
            log.info("{} email {} was already queued", type, dedupeKey);
        }
    }

    /**
     * Closes a user's emails of one type that aren't sent yet, in the caller's transaction (required). One that is
     * being sent at this moment can still arrive, but is not retried.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void skipPending(UUID userId, EmailType type) {
        repository.skipPending(userId, type);
    }

    /**
     * Tells how long to wait when {@code max} emails of a type were already queued within the last {@code window};
     * zero when another one is allowed. Counted in the DB, so it holds across restarts and API instances. Parallel
     * requests can exceed it slightly.
     */
    public Duration waitForLimit(EmailType type, int max, Duration window) {
        Instant now = clock.instant();
        return repository.findNthNewestCreatedAt(type, max)
                .map(createdAt -> Duration.between(now, createdAt.plus(window)))
                .filter(Duration::isPositive)
                .orElse(Duration.ZERO);
    }
}
