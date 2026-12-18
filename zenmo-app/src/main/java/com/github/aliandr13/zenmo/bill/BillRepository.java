package com.github.aliandr13.zenmo.bill;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * Repository for bills.
 */
public interface BillRepository {

    /**
     * Returns the bills of a user, ordered by name (ignoring case).
     */
    List<Bill> findByUserIdOrderByName(UUID userId);

    /**
     * Finds a bill by id and owner user.
     */
    Optional<Bill> findByIdAndUserId(UUID id, UUID userId);

    /**
     * Like {@link #findByIdAndUserId}, but locks the row ({@code SELECT ... FOR NO KEY UPDATE}) until the surrounding
     * transaction ends: a transaction linked to the bill meanwhile ({@link #findByIdAndUserIdForShare}) waits, so it
     * is checked against the bill as saved.
     */
    Optional<Bill> findByIdAndUserIdForUpdate(UUID id, UUID userId);

    /**
     * Like {@link #findByIdAndUserId}, but takes a shared row lock ({@code SELECT ... FOR SHARE}) until the
     * surrounding transaction ends, so the bill (its currency) can't change before a transaction linked to it is saved.
     */
    Optional<Bill> findByIdAndUserIdForShare(UUID id, UUID userId);

    /**
     * Locks the transactions linked to the bill ({@code SELECT ... FOR UPDATE}, in id order) until the surrounding
     * transaction ends.
     */
    void lockPaymentsByIdAndUserId(UUID id, UUID userId);

    /**
     * Returns whether a transaction linked to the bill has a currency other than {@code currency} (ignoring case).
     */
    boolean existsPaymentWithOtherCurrency(UUID id, UUID userId, String currency);

    /**
     * Returns the payments (linked transactions, any status) of each of the user's bills that has one: the newest
     * date, and those dated on or after {@code from}, oldest first. Bills without a payment are left out.
     */
    Map<UUID, BillPayments> findPaymentsByUserId(UUID userId, LocalDate from);

    /**
     * Like {@link #findPaymentsByUserId}, for one bill; {@link BillPayments#NONE} when it has no payment.
     */
    BillPayments findPaymentsByIdAndUserId(UUID id, UUID userId, LocalDate from);

    /**
     * Returns whether the user has a bill paid from {@code accountId} whose currency differs (ignoring case) from
     * {@code currency}.
     */
    boolean existsByAccountIdWithOtherCurrency(UUID userId, UUID accountId, String currency);

    /**
     * Saves a new bill.
     *
     * @throws org.springframework.dao.DuplicateKeyException if the user already has a bill with this name
     *     (case-insensitive)
     */
    void save(Bill bill);

    /**
     * Replaces name, due day, expected amount, currency and paying account of a bill owned by the bill's user.
     *
     * @return number of rows updated (0 when the bill does not exist for the user)
     * @throws org.springframework.dao.DuplicateKeyException if another bill of the user has this name
     *     (case-insensitive)
     */
    int update(Bill bill);

    /**
     * Deletes a bill by id if it belongs to the user.
     *
     * @return the number of rows deleted (0 if there is no such bill for the user)
     */
    int deleteByIdAndUserId(UUID id, UUID userId);
}
