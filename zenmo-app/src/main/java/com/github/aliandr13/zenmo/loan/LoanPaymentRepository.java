package com.github.aliandr13.zenmo.loan;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * Repository for loan payments.
 */
public interface LoanPaymentRepository {

    /**
     * Returns the payments of one loan of the user, oldest first (payment date, then creation), with the read-only
     * fields ({@code fromAccountId}, {@code transferId}, {@code interestCategoryId}) filled.
     */
    List<LoanPayment> findByUserIdAndAccountId(UUID userId, UUID accountId);

    /**
     * Finds a payment by id and owner user and locks its row ({@code SELECT ... FOR UPDATE}) until the surrounding
     * transaction ends. The read-only fields are not filled. Must be called inside a transaction.
     */
    Optional<LoanPayment> findByIdAndUserIdForUpdate(UUID id, UUID userId);

    /**
     * Returns the principal of all payments (any status) of a loan of the user, except {@code excludedId} (may be
     * {@code null}); 0 when there are none.
     */
    BigDecimal sumPrincipal(UUID userId, UUID accountId, UUID excludedId);

    /**
     * Returns the earliest payment date (any status) of a loan of the user; empty when it has no payments.
     */
    Optional<LocalDate> findFirstPaymentDate(UUID userId, UUID accountId);

    /**
     * Returns the totals of the POSTED payments of one loan of the user ({@link LoanTotals#NONE} when there are none).
     */
    LoanTotals postedTotals(UUID userId, UUID accountId);

    /**
     * Returns the totals of the POSTED payments per loan of the user. Loans without posted payments are not in the
     * map.
     */
    Map<UUID, LoanTotals> postedTotalsByAccount(UUID userId);

    /**
     * Saves a payment.
     */
    void save(LoanPayment payment);

    /**
     * Updates the date, post date, status, total and interest of a payment owned by {@code payment.getUserId()}.
     *
     * @return the number of rows updated (0 if the payment no longer exists)
     */
    int update(LoanPayment payment);

    /**
     * Deletes a payment by id if it belongs to the user (its transactions must be deleted first, or they keep a
     * {@code NULL} {@code loan_payment_id}).
     *
     * @return the number of rows deleted
     */
    int deleteByIdAndUserId(UUID id, UUID userId);
}
