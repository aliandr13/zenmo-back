package com.github.aliandr13.zenmo.email;

import com.github.aliandr13.zenmo.user.AppUser;
import java.util.UUID;

/**
 * A queued email claimed for sending. Type and params are kept as stored, so a row this version can't read fails on its
 * own instead of blocking the queue.
 *
 * @param id       outbox row
 * @param user     recipient, read together with the claim
 * @param type     name of an {@link EmailType}
 * @param params   JSON object with the renderer's parameters
 * @param attempts number of attempts, including the current one
 */
public record OutboxEmail(UUID id, AppUser user, String type, String params, int attempts) {
}
