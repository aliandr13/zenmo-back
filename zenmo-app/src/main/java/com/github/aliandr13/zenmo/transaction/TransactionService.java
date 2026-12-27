package com.github.aliandr13.zenmo.transaction;

import com.github.aliandr13.zenmo.account.Account;
import com.github.aliandr13.zenmo.account.AccountRepository;
import com.github.aliandr13.zenmo.account.AccountType;
import com.github.aliandr13.zenmo.bill.Bill;
import com.github.aliandr13.zenmo.bill.BillRepository;
import com.github.aliandr13.zenmo.category.CategoryRepository;
import com.github.aliandr13.zenmo.common.ConflictException;
import com.github.aliandr13.zenmo.common.NotFoundException;
import com.github.aliandr13.zenmo.security.AuthFacade;
import com.github.aliandr13.zenmo.security.CurrentUser;
import com.github.aliandr13.zenmo.transaction.dto.TransactionRequest;
import com.github.aliandr13.zenmo.transaction.dto.TransactionResponse;
import com.github.aliandr13.zenmo.utils.StringUtils;
import com.github.aliandr13.zenmo.utils.UuidUtils;
import java.time.Instant;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Function;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Application service for transaction operations.
 */
@Slf4j
@Service
public class TransactionService {

    private final TransactionRepository transactionRepository;
    private final AccountRepository accountRepository;
    private final CategoryRepository categoryRepository;
    private final BillRepository billRepository;
    private final AuthFacade authFacade;

    /**
     * Constructor.
     */
    public TransactionService(
            TransactionRepository transactionRepository,
            AccountRepository accountRepository,
            CategoryRepository categoryRepository,
            BillRepository billRepository,
            AuthFacade authFacade) {
        this.transactionRepository = transactionRepository;
        this.accountRepository = accountRepository;
        this.categoryRepository = categoryRepository;
        this.billRepository = billRepository;
        this.authFacade = authFacade;
    }

    /**
     * Returns a page of transactions for the current user, optionally filtered. Filtering by an account that is
     * missing or belongs to another user returns an empty page (the query is scoped by user), not 404.
     */
    @Transactional(readOnly = true)
    public Page<TransactionResponse> list(
            Optional<UUID> accountId,
            Optional<LocalDate> fromDate,
            Optional<LocalDate> toDate,
            Pageable pageable) {
        CurrentUser user = authFacade.currentUser();
        if (accountId.isPresent()) {
            return transactionRepository
                    .findByUserIdAndAccountIdOrderByTransactionDateDescCreatedAtDesc(
                            user.userId(), accountId.get(), pageable)
                    .map(TransactionResponse::from);
        }
        if (fromDate.isPresent() && toDate.isPresent()) {
            return transactionRepository
                    .findByUserIdAndTransactionDateBetweenOrderByTransactionDateDescCreatedAtDesc(
                            user.userId(), fromDate.get(), toDate.get(), pageable)
                    .map(TransactionResponse::from);
        }
        return transactionRepository
                .findByUserIdOrderByTransactionDateDescCreatedAtDesc(user.userId(), pageable)
                .map(TransactionResponse::from);
    }

    /**
     * Returns a single transaction by id for the current user.
     */
    @Transactional(readOnly = true)
    public TransactionResponse get(UUID id) {
        CurrentUser user = authFacade.currentUser();
        Transaction txn = transactionRepository
                .findByIdAndUserId(id, user.userId())
                .orElseThrow(() -> new NotFoundException("Transaction not found"));
        return TransactionResponse.from(txn);
    }

    /**
     * Creates a new transaction for the current user.
     *
     * <p>A {@link TransactionStatus#POSTED} transaction adds its signed amount to the account's current
     * balance (negative = money out, positive = money in). A pending transaction leaves the balance as is.
     *
     * <p>The account is locked ({@link AccountLocks}) before it is checked, so the checks still hold when the row is
     * written.
     */
    @Transactional
    public TransactionResponse create(TransactionRequest request) {
        CurrentUser user = authFacade.currentUser();
        log.info("Transaction create requested: account={}, status={}", request.accountId(), request.status());
        // Locked until the commit, so a concurrent currency change or delete of the account waits for the insert.
        Map<UUID, Account> accounts = AccountLocks.lock(accountRepository, user.userId(), request.accountId());
        validate("create", null, request, user, id -> Optional.ofNullable(accounts.get(id)));
        // Microseconds, as stored (TIMESTAMPTZ), so the response matches a later read.
        Transaction txn = toTransaction(UuidUtils.uuidV7(), user.userId(), request,
                Instant.now().truncatedTo(ChronoUnit.MICROS));
        transactionRepository.save(txn);
        new BalanceChanges().add(txn).applyTo(accountRepository, user.userId());
        log.info("Transaction created: id={}, account={}, status={}, postDate={}, balanceAdjusted={}",
                txn.getId(), txn.getAccountId(), txn.getStatus(), txn.getPostDate(),
                txn.getStatus() == TransactionStatus.POSTED);
        return TransactionResponse.from(txn);
    }

    /**
     * Updates a transaction of the current user.
     *
     * <p>The balance effect of the old version is reversed (if it was {@link TransactionStatus#POSTED}) and the
     * effect of the new version is applied (if it is POSTED). This covers PENDING → POSTED, POSTED → PENDING,
     * amount changes and moving the transaction to another account.
     *
     * <p>One leg of a transfer cannot be updated here (409); use the transfer endpoints.
     *
     * <p>The accounts (old and new) are locked first, then the row (see {@link #lock}), so two concurrent updates of
     * the same transaction cannot both apply the same balance change.
     */
    @Transactional
    public TransactionResponse update(UUID id, TransactionRequest request) {
        CurrentUser user = authFacade.currentUser();
        log.info("Transaction update requested: id={}, account={}, status={}",
                id, request.accountId(), request.status());
        Locked locked = lock("update", user, id, request.accountId())
                .orElseThrow(() -> rejected("update", id, new NotFoundException("Transaction not found")));
        Transaction existing = locked.txn();
        rejectTransferLeg("update", existing);
        validate("update", id, request, user, accountId -> Optional.ofNullable(locked.accounts().get(accountId)));
        Transaction updated = toTransaction(id, user.userId(), request, existing.getCreatedAt());
        if (transactionRepository.update(updated) == 0) {
            throw rejected("update", id, new NotFoundException("Transaction not found"));
        }
        new BalanceChanges().reverse(existing).add(updated).applyTo(accountRepository, user.userId());
        log.info("Transaction updated: id={}, account={} -> {}, status={} -> {}, postDate={} -> {}",
                id, existing.getAccountId(), updated.getAccountId(),
                existing.getStatus(), updated.getStatus(), existing.getPostDate(), updated.getPostDate());
        return TransactionResponse.from(updated);
    }

    /**
     * Deletes a transaction by id for the current user. Idempotent: a missing transaction (or one of another user)
     * is a no-op, not an error.
     *
     * <p>One leg of a transfer cannot be deleted here (409); use the transfer endpoints.
     *
     * <p>Deleting a {@link TransactionStatus#POSTED} transaction reverses its effect on the account balance. The
     * account and then the row are locked while it is read, so two concurrent deletes cannot both reverse it.
     */
    @Transactional
    public void delete(UUID id) {
        CurrentUser user = authFacade.currentUser();
        log.info("Transaction delete requested: id={}", id);
        Optional<Locked> found = lock("delete", user, id, null);
        if (found.isEmpty()) {
            log.info("Transaction delete no-op (not found for user): id={}", id);
            return;
        }
        Transaction txn = found.get().txn();
        rejectTransferLeg("delete", txn);
        if (transactionRepository.deleteByIdAndUserId(id, user.userId()) == 0) {
            log.info("Transaction delete no-op (row gone before delete): id={}", id);
            return;
        }
        new BalanceChanges().reverse(txn).applyTo(accountRepository, user.userId());
        // status=POSTED means the balance was reversed.
        log.info("Transaction deleted: id={}, account={}, status={}", id, txn.getAccountId(), txn.getStatus());
    }

    /**
     * A transaction locked together with its accounts (old and new, those found), by id.
     */
    private record Locked(Transaction txn, Map<UUID, Account> accounts) {
    }

    /**
     * Locks the accounts (the transaction's current account, read without a lock, and {@code newAccountId}) in
     * ascending id order, then the transaction row: deleting an account locks it before its transactions, so the
     * other order could deadlock. Empty when the transaction is missing.
     *
     * @throws ConflictException if the transaction moved, between the unlocked read and the locks, to an account that
     *                           is not locked (moving it to {@code newAccountId}, e.g. the same edit by someone else,
     *                           is fine)
     */
    private Optional<Locked> lock(String operation, CurrentUser user, UUID id, UUID newAccountId) {
        Optional<Transaction> read = transactionRepository.findByIdAndUserId(id, user.userId());
        if (read.isEmpty()) {
            return Optional.empty();
        }
        UUID accountId = read.get().getAccountId();
        Map<UUID, Account> accounts = AccountLocks.lock(accountRepository, user.userId(), accountId, newAccountId);
        Optional<Transaction> locked = transactionRepository.findByIdAndUserIdForUpdate(id, user.userId());
        if (locked.isPresent() && !locked.get().getAccountId().equals(accountId)
                && !locked.get().getAccountId().equals(newAccountId)) {
            throw rejected(operation, id, new ConflictException(
                    "This transaction was changed at the same time; please try again"));
        }
        return locked.map(t -> new Locked(t, accounts));
    }

    /**
     * Checks that the account (and the category, if given) exist and belong to the user, that it is not a loan, that
     * the currency matches the account, that a POSTED transaction has a post date that is not before its transaction
     * date, and that a transaction paying a bill is an expense in the currency of a bill of the user. {@code accounts}
     * looks up an account of the user by id (an update passes the locked ones). Rejections are logged with the
     * operation ({@code create}/{@code update}).
     */
    private void validate(String operation, UUID txnId, TransactionRequest request, CurrentUser user,
                          Function<UUID, Optional<Account>> accounts) {
        Account account = accounts.apply(request.accountId())
                .orElseThrow(() -> rejected(operation, txnId, new NotFoundException("Account not found")));
        if (account.getType() == AccountType.LOAN) {
            // Its balance must follow its loan payments (principal paid, remaining amount).
            throw rejected(operation, txnId, new IllegalArgumentException(
                    "Money moves on a loan only through its loan payments"));
        }
        if (!account.getCurrency().equalsIgnoreCase(request.currency())) {
            throw rejected(operation, txnId, new IllegalArgumentException(
                    "Transaction currency " + request.currency()
                            + " does not match account currency " + account.getCurrency()));
        }
        if (request.categoryId() != null
                && !categoryRepository.existsByIdAndUserId(request.categoryId(), user.userId())) {
            throw rejected(operation, txnId, new NotFoundException("Category not found"));
        }
        if (request.billId() != null) {
            validateBill(operation, txnId, request, user);
        }
        if (request.status() == TransactionStatus.POSTED && request.postDate() == null) {
            throw rejected(operation, txnId,
                    new IllegalArgumentException("Posted date is required when status is POSTED"));
        }
        // Only checked for POSTED: a PENDING request's postDate is discarded (see toTransaction), so it can't be wrong.
        if (request.status() == TransactionStatus.POSTED && request.postDate().isBefore(request.transactionDate())) {
            throw rejected(operation, txnId,
                    new IllegalArgumentException("Posted date cannot be before the transaction date"));
        }
    }

    /**
     * Checks the bill a transaction pays. The bill is share-locked until the transaction is saved, so its currency
     * can't change in between (a bill update waits) and it can't be deleted (the foreign key holds).
     */
    private void validateBill(String operation, UUID txnId, TransactionRequest request, CurrentUser user) {
        // Same message for a missing bill and one of another user, so their ids are not disclosed.
        Bill bill = billRepository.findByIdAndUserIdForShare(request.billId(), user.userId())
                .orElseThrow(() -> rejected(operation, txnId, new IllegalArgumentException("Bill not found")));
        if (request.amount().signum() >= 0) {
            throw rejected(operation, txnId, new IllegalArgumentException("Only an expense can pay a bill"));
        }
        if (!bill.getCurrency().equalsIgnoreCase(request.currency())) {
            throw rejected(operation, txnId, new IllegalArgumentException(
                    "Transaction currency " + request.currency() + " does not match bill currency "
                            + bill.getCurrency()));
        }
    }

    /**
     * Rejects editing or deleting one leg of a transfer, or one part of a loan payment, on its own, which would leave
     * the accounts (or the payment) out of sync.
     */
    private static void rejectTransferLeg(String operation, Transaction txn) {
        if (txn.getLoanPaymentId() != null) {
            throw rejected(operation, txn.getId(), new ConflictException(
                    "This transaction is part of a loan payment; edit or delete the loan payment instead"));
        }
        if (txn.getTransferId() != null) {
            throw rejected(operation, txn.getId(), new ConflictException(
                    "This transaction is part of a transfer; edit or delete the transfer instead"));
        }
    }

    private static <E extends RuntimeException> E rejected(String operation, UUID txnId, E ex) {
        log.warn("Transaction {} rejected: id={}: {}", operation, txnId, ex.getMessage());
        return ex;
    }

    /**
     * Builds the transaction to store. A PENDING transaction never keeps a post date.
     */
    private static Transaction toTransaction(UUID id, UUID userId, TransactionRequest request, Instant createdAt) {
        return new Transaction(
                id,
                userId,
                request.accountId(),
                request.categoryId(),
                request.transactionDate(),
                request.status() == TransactionStatus.POSTED ? request.postDate() : null,
                request.amount(),
                request.currency(),
                StringUtils.trimToNull(request.description()),
                request.merchant(),
                request.status(),
                createdAt,
                null,
                null,
                null,
                request.billId()
        );
    }
}
