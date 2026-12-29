package com.github.aliandr13.zenmo.auth;

import com.github.aliandr13.zenmo.email.EmailType;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

/**
 * Repository for the one-time tokens in emailed links. A token belongs to the type of its email: a confirmation link
 * can't reset a password.
 */
public interface EmailTokenRepository {

    /**
     * Saves a token's hash.
     */
    void save(UUID userId, EmailType type, String tokenHash, Instant expiresAt, Instant createdAt);

    /**
     * Finds the user of a token of this type that is still valid at {@code now}.
     */
    Optional<UUID> findUserId(EmailType type, String tokenHash, Instant now);

    /**
     * Deletes one token.
     *
     * @return whether it existed
     */
    boolean delete(String tokenHash);

    /**
     * Deletes a user's tokens of one type.
     */
    void deleteByUserIdAndType(UUID userId, EmailType type);

    /**
     * Deletes all tokens of a user.
     */
    void deleteByUserId(UUID userId);

    /**
     * Deletes the tokens of a user that expired before {@code now}.
     */
    void deleteExpired(UUID userId, Instant now);
}
