package com.github.aliandr13.zenmo.email;

import java.util.UUID;

/**
 * A queued email claimed for sending. Type and params are kept as stored, so a row this version can't read fails on its
 * own instead of blocking the queue.
 *
 * @param id       outbox row
 * @param userId   recipient
 * @param type     name of an {@link EmailType}
 * @param params   JSON object with the renderer's parameters
 * @param attempts number of attempts, including the current one
 */
public record OutboxEmail(UUID id, UUID userId, String type, String params, int attempts) {
}
