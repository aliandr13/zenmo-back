package com.github.aliandr13.zenmo.auth;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

/**
 * Repository for the tokens in confirmation links.
 */
public interface EmailVerificationTokenRepository {

    /**
     * Saves a token's hash.
     */
    void save(UUID userId, String tokenHash, Instant expiresAt, Instant createdAt);

    /**
     * Finds the user of a token that is still valid at {@code now}.
     */
    Optional<UUID> findUserId(String tokenHash, Instant now);

    /**
     * Deletes one token.
     *
     * @return whether it existed
     */
    boolean delete(String tokenHash);

    /**
     * Deletes all tokens of a user.
     */
    void deleteByUserId(UUID userId);

    /**
     * Deletes the tokens of a user that expired before {@code now}.
     */
    void deleteExpired(UUID userId, Instant now);
}
