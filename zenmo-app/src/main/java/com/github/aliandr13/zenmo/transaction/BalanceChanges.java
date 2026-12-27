package com.github.aliandr13.zenmo.transaction;

import com.github.aliandr13.zenmo.account.AccountRepository;
import java.math.BigDecimal;
import java.util.Map;
import java.util.SortedMap;
import java.util.TreeMap;
import java.util.UUID;

/**
 * Collects the balance effect of {@link TransactionStatus#POSTED} transactions per account and applies the net change
 * of each account once, in ascending account-id order.
 *
 * <p>The fixed order matters when one request changes two accounts (a transfer, or a transaction moved to another
 * account): {@code adjustBalance} locks the account row, so two requests touching accounts A and B in opposite order
 * could otherwise deadlock. Pending transactions don't affect the balance and are ignored.
 */
public final class BalanceChanges {

    private final SortedMap<UUID, BigDecimal> deltas = new TreeMap<>();

    /**
     * Adds the effect of a transaction (its signed amount, if it is POSTED).
     */
    public BalanceChanges add(Transaction txn) {
        if (txn.getStatus() == TransactionStatus.POSTED) {
            deltas.merge(txn.getAccountId(), txn.getAmount(), BigDecimal::add);
        }
        return this;
    }

    /**
     * Reverses the effect of a transaction (subtracts its signed amount, if it is POSTED).
     */
    public BalanceChanges reverse(Transaction txn) {
        if (txn.getStatus() == TransactionStatus.POSTED) {
            deltas.merge(txn.getAccountId(), txn.getAmount().negate(), BigDecimal::add);
        }
        return this;
    }

    /**
     * Applies the net change of each account in ascending account-id order; accounts whose net change is zero are
     * skipped.
     */
    public void applyTo(AccountRepository accountRepository, UUID userId) {
        for (Map.Entry<UUID, BigDecimal> e : deltas.entrySet()) {
            if (e.getValue().signum() != 0) {
                accountRepository.adjustBalance(e.getKey(), userId, e.getValue());
            }
        }
    }
}
