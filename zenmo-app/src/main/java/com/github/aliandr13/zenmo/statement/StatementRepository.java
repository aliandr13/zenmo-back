package com.github.aliandr13.zenmo.statement;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * Repository for statements. The read methods return each statement with the credits paid against it
 * ({@link PaidStatement}).
 */
public interface StatementRepository {

    /**
     * Returns the statements of one account of the user, newest closing date first.
     */
    List<PaidStatement> findByUserIdAndAccountId(UUID userId, UUID accountId);

    /**
     * Returns a statement of the user by id and account.
     */
    Optional<PaidStatement> findByIdAndUserIdAndAccountId(UUID id, UUID userId, UUID accountId);

    /**
     * Returns the latest statement (newest closing date) of one account of the user.
     */
    Optional<PaidStatement> findLatestByUserIdAndAccountId(UUID userId, UUID accountId);

    /**
     * Returns the latest statement of each account of the user that has one, by account id.
     */
    Map<UUID, PaidStatement> findLatestByUserId(UUID userId);

    /**
     * Saves a statement.
     *
     * @throws org.springframework.dao.DuplicateKeyException if the account already has a statement with this closing
     *                                                        date
     */
    void save(Statement statement);

    /**
     * Updates the closing date, due date and balance of a statement of the user and account.
     *
     * @return the number of rows updated (0 if there is no such statement)
     * @throws org.springframework.dao.DuplicateKeyException if another statement of the account has this closing date
     */
    int update(Statement statement);

    /**
     * Deletes a statement by id if it belongs to the user and account.
     *
     * @return the number of rows deleted
     */
    int deleteByIdAndUserIdAndAccountId(UUID id, UUID userId, UUID accountId);
}
