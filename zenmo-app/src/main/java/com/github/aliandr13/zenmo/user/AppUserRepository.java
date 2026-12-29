package com.github.aliandr13.zenmo.user;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

/**
 * Repository for users.
 */
public interface AppUserRepository {

    /**
     * Finds a user by email (case-insensitive).
     */
    Optional<AppUser> findByEmail(String email);

    /**
     * Finds a user by id.
     */
    Optional<AppUser> findById(UUID id);

    /**
     * Like {@link #findByEmail}, and locks the row {@code FOR SHARE} until the end of the transaction: a password
     * reset waits, other logins don't.
     */
    Optional<AppUser> findByEmailForShare(String email);

    /**
     * Like {@link #findById}, with the lock of {@link #findByEmailForShare}.
     */
    Optional<AppUser> findByIdForShare(UUID id);

    /**
     * Saves a user.
     *
     * @throws org.springframework.dao.DuplicateKeyException if the email is already registered
     */
    void save(AppUser user);

    /**
     * Records when the email address was confirmed; keeps the first time if it already is. Locks the user's row until
     * the end of the transaction.
     */
    void markEmailVerified(UUID id, Instant verifiedAt);

    /**
     * Sets a new password and does the same as {@link #markEmailVerified}.
     */
    void resetPassword(UUID id, String passwordHash, Instant verifiedAt);
}
