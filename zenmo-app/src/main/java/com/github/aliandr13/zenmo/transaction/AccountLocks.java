package com.github.aliandr13.zenmo.transaction;

import com.github.aliandr13.zenmo.account.Account;
import com.github.aliandr13.zenmo.repository.AccountRepository;
import java.util.Arrays;
import java.util.HashMap;
import java.util.Map;
import java.util.SortedSet;
import java.util.TreeSet;
import java.util.UUID;

/**
 * Locks accounts ({@link AccountRepository#findByIdAndUserIdForUpdate}, {@code FOR NO KEY UPDATE}) in ascending id
 * order, the order {@link BalanceChanges} adjusts them.
 *
 * <p>A create (a transaction, a transfer, a loan payment) locks its accounts before checking them, so a concurrent
 * archive, currency change or delete of an account waits until the new rows are written.
 *
 * <p>An edit or delete of rows that hang off accounts (a transaction, a transfer's legs, a loan payment) locks the
 * accounts first and the rows after: deleting an account locks the account and then its rows (the cascade), so locking
 * in the other order could deadlock with it. The lock doesn't block inserts that reference the account, so a transfer
 * being created (which inserts its legs before adjusting the balances) can't deadlock with it either.
 */
public final class AccountLocks {

    private AccountLocks() {
    }

    /**
     * Locks the given accounts of the user ({@code null}s and duplicates skipped) in ascending id order and returns
     * those found, by id.
     */
    public static Map<UUID, Account> lock(AccountRepository accountRepository, UUID userId, Iterable<UUID> ids) {
        SortedSet<UUID> sorted = new TreeSet<>();
        for (UUID id : ids) {
            if (id != null) {
                sorted.add(id);
            }
        }
        Map<UUID, Account> accounts = new HashMap<>();
        for (UUID id : sorted) {
            accountRepository.findByIdAndUserIdForUpdate(id, userId).ifPresent(a -> accounts.put(id, a));
        }
        return accounts;
    }

    /**
     * Same as {@link #lock(AccountRepository, UUID, Iterable)} with the ids given one by one.
     */
    public static Map<UUID, Account> lock(AccountRepository accountRepository, UUID userId, UUID... ids) {
        return lock(accountRepository, userId, Arrays.asList(ids));
    }
}
