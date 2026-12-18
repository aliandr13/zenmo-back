package com.github.aliandr13.zenmo.repository;

import com.github.aliandr13.zenmo.account.Account;
import com.github.aliandr13.zenmo.account.AccountColumn;
import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * Repository for accounts.
 */
public interface AccountRepository {

    /**
     * Returns accounts for a user, newest first.
     */
    List<Account> findByUserIdOrderByCreatedDesc(UUID userId);

    /**
     * Finds an account by id and owner user.
     */
    Optional<Account> findByIdAndUserId(UUID id, UUID userId);

    /**
     * Like {@link #findByIdAndUserId}, but locks the row ({@code SELECT ... FOR NO KEY UPDATE}) until the surrounding
     * transaction ends, so a concurrent balance change ({@link #adjustBalance}), account update or delete waits
     * instead of overwriting what was read. Not {@code FOR UPDATE}: inserting a row that references the account
     * (a transaction, a transfer leg) takes {@code FOR KEY SHARE} on it and is not blocked, so a lock holder can't
     * deadlock with a transfer being created on the same accounts (#35). Must be called inside a transaction.
     */
    Optional<Account> findByIdAndUserIdForUpdate(UUID id, UUID userId);

    /**
     * Like {@link #findByIdAndUserId}, but takes a shared row lock ({@code SELECT ... FOR SHARE}) until the surrounding
     * transaction ends: the account can't be updated (e.g. its currency changed or archived) or deleted meanwhile,
     * while rows that only reference it (transactions, bills) can still be written. Must be called inside a
     * transaction.
     */
    Optional<Account> findByIdAndUserIdForShare(UUID id, UUID userId);

    /**
     * Saves an account.
     *
     * @throws org.springframework.dao.DuplicateKeyException if the user already has an account with this name and type
     */
    void save(Account account);

    /**
     * Updates only the given columns of an account (row must belong to the user), in one {@code UPDATE}. A
     * {@code null} value sets the column to NULL; {@link Enum} values are stored by name.
     *
     * @param changes the columns to set and their new values; must not be empty
     * @return number of rows updated (0 when the account does not exist for the user)
     * @throws IllegalArgumentException if {@code changes} is empty
     * @throws org.springframework.dao.DuplicateKeyException if another account of the user has this name and type
     */
    int updateColumns(UUID id, UUID userId, Map<AccountColumn, ?> changes);

    /**
     * Atomically adds {@code delta} to the account's current balance (negative delta decreases it).
     *
     * @return number of rows updated (0 when the account does not exist for the user)
     */
    int adjustBalance(UUID id, UUID userId, BigDecimal delta);

    /**
     * Deletes an account by id if it belongs to the user.
     *
     * @return the number of rows deleted (0 if there is no such account for the user)
     */
    int deleteByIdAndUserId(UUID id, UUID userId);
}
