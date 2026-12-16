package com.github.aliandr13.zenmo.transaction;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;

/**
 * Repository for transactions.
 */
public interface TransactionRepository {

    /**
     * Returns a page of transactions for a user, newest first.
     */
    Page<Transaction> findByUserIdOrderByTransactionDateDescCreatedAtDesc(UUID userId, Pageable pageable);

    /**
     * Returns a page of transactions for a user and account, newest first.
     */
    Page<Transaction> findByUserIdAndAccountIdOrderByTransactionDateDescCreatedAtDesc(
            UUID userId, UUID accountId, Pageable pageable);

    /**
     * Returns a page of transactions for a user in a date range, newest first.
     */
    Page<Transaction> findByUserIdAndTransactionDateBetweenOrderByTransactionDateDescCreatedAtDesc(
            UUID userId, LocalDate from, LocalDate to, Pageable pageable);

    /**
     * Returns the sum of the PENDING transactions of one account of the user; 0 when there are none.
     */
    BigDecimal sumPendingByUserIdAndAccountId(UUID userId, UUID accountId);

    /**
     * Returns the sum of the PENDING transactions per account of the user. Accounts without pending transactions
     * are not in the map.
     */
    Map<UUID, BigDecimal> sumPendingByAccountForUserId(UUID userId);

    /**
     * Returns the sum of the POSTED transactions of one account of the user posted after {@code date} (a transaction
     * without a post date counts on its transaction date); 0 when there are none. The account's current balance minus
     * this sum is its balance at the end of {@code date}.
     */
    BigDecimal sumPostedAfterByUserIdAndAccountId(UUID userId, UUID accountId, LocalDate date);

    /**
     * Finds a transaction by id and owner user.
     */
    Optional<Transaction> findByIdAndUserId(UUID id, UUID userId);

    /**
     * Like {@link #findByIdAndUserId}, but locks the row ({@code SELECT ... FOR UPDATE}) until the surrounding
     * transaction ends, so concurrent updates/deletes of the same transaction are serialized. Must be called inside
     * a transaction.
     */
    Optional<Transaction> findByIdAndUserIdForUpdate(UUID id, UUID userId);

    /**
     * Returns the legs of a transfer of the user, ordered by id (empty if there is no such transfer; one leg if the
     * other leg's account was deleted).
     */
    List<Transaction> findByTransferIdAndUserId(UUID transferId, UUID userId);

    /**
     * Like {@link #findByTransferIdAndUserId}, but locks the legs ({@code SELECT ... FOR UPDATE}, in id order) until
     * the surrounding transaction ends. Must be called inside a transaction.
     */
    List<Transaction> findByTransferIdAndUserIdForUpdate(UUID transferId, UUID userId);

    /**
     * Deletes all legs of a transfer of the user.
     *
     * @return the number of rows deleted
     */
    int deleteByTransferIdAndUserId(UUID transferId, UUID userId);

    /**
     * Returns the transactions of a loan payment of the user, ordered by id, without locking them.
     */
    List<Transaction> findByLoanPaymentIdAndUserId(UUID loanPaymentId, UUID userId);

    /**
     * Returns the transactions of a loan payment of the user and locks them ({@code SELECT ... FOR UPDATE}, in id
     * order) until the surrounding transaction ends. Must be called inside a transaction.
     */
    List<Transaction> findByLoanPaymentIdAndUserIdForUpdate(UUID loanPaymentId, UUID userId);

    /**
     * Deletes all transactions of a loan payment of the user.
     *
     * @return the number of rows deleted
     */
    int deleteByLoanPaymentIdAndUserId(UUID loanPaymentId, UUID userId);

    /**
     * Saves a transaction (including its {@code transferId} and {@code loanPaymentId}).
     */
    void save(Transaction txn);

    /**
     * Updates the editable fields of an existing transaction owned by {@code txn.getUserId()}.
     * {@code id}, {@code userId}, {@code createdAt}, {@code transferId} and {@code loanPaymentId} are not changed.
     *
     * @return the number of rows updated (0 if the transaction no longer exists)
     */
    int update(Transaction txn);

    /**
     * Deletes a transaction by id if it belongs to the user.
     *
     * @return the number of rows deleted (0 if there is no such transaction for the user)
     */
    int deleteByIdAndUserId(UUID id, UUID userId);
}
