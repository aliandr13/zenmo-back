package com.github.aliandr13.zenmo.auth;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

/**
 * Repository for refresh tokens.
 */
public interface RefreshTokenRepository {

    /**
     * Finds a token by its hash.
     */
    Optional<RefreshToken> findByTokenHash(String tokenHash);

    /**
     * Deletes expired tokens.
     */
    long deleteByExpiresAtBefore(Instant instant);

    /**
     * Saves a refresh token.
     */
    void save(RefreshToken token);

    /**
     * Deletes a refresh token.
     *
     * @return whether it still existed
     */
    boolean delete(RefreshToken token);

    /**
     * Deletes all refresh tokens of a user, which ends their sessions once the access tokens expire.
     */
    void deleteByUserId(UUID userId);
}
