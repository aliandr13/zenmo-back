package com.github.aliandr13.zenmo.transfer;

import com.github.aliandr13.zenmo.account.Account;
import com.github.aliandr13.zenmo.account.AccountRepository;
import com.github.aliandr13.zenmo.account.AccountType;
import com.github.aliandr13.zenmo.common.ConflictException;
import com.github.aliandr13.zenmo.common.NotFoundException;
import com.github.aliandr13.zenmo.security.AuthFacade;
import com.github.aliandr13.zenmo.security.CurrentUser;
import com.github.aliandr13.zenmo.transaction.AccountLocks;
import com.github.aliandr13.zenmo.transaction.BalanceChanges;
import com.github.aliandr13.zenmo.transaction.Transaction;
import com.github.aliandr13.zenmo.transaction.TransactionRepository;
import com.github.aliandr13.zenmo.transaction.TransactionStatus;
import com.github.aliandr13.zenmo.transfer.dto.TransferRequest;
import com.github.aliandr13.zenmo.transfer.dto.TransferResponse;
import com.github.aliandr13.zenmo.utils.StringUtils;
import com.github.aliandr13.zenmo.utils.UuidUtils;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Application service for transfers between two accounts of the current user.
 *
 * <p>A transfer is stored as two transaction rows ("legs") sharing one {@code transferId}: the outgoing leg on the
 * source account (negative amount) and the incoming leg on the destination account (positive amount). Both legs have
 * the same status, dates and description and no category or merchant, so they move both balances when POSTED and
 * are not spending or income. Legs can only be changed through this service.
 */
@Slf4j
@Service
public class TransferService {

    private final TransactionRepository transactionRepository;
    private final AccountRepository accountRepository;
    private final AuthFacade authFacade;

    /**
     * Constructor.
     */
    public TransferService(
            TransactionRepository transactionRepository,
            AccountRepository accountRepository,
            AuthFacade authFacade) {
        this.transactionRepository = transactionRepository;
        this.accountRepository = accountRepository;
        this.authFacade = authFacade;
    }

    /**
     * Returns a transfer of the current user by id.
     */
    @Transactional(readOnly = true)
    public TransferResponse get(UUID id) {
        CurrentUser user = authFacade.currentUser();
        List<Transaction> legs = transactionRepository.findByTransferIdAndUserId(id, user.userId());
        if (legs.isEmpty()) {
            throw new NotFoundException("Transfer not found");
        }
        return TransferResponse.from(id, legs);
    }

    /**
     * Creates a transfer for the current user. If it is POSTED, the amount is subtracted from the source account and
     * added to the destination account in the same database transaction.
     *
     * <p>Both accounts are locked ({@link AccountLocks}, ascending id order) before they are checked, so the checks
     * still hold when the legs are written.
     */
    @Transactional
    public TransferResponse create(TransferRequest request) {
        CurrentUser user = authFacade.currentUser();
        log.info("Transfer create requested: from={}, to={}, status={}",
                request.fromAccountId(), request.toAccountId(), request.status());
        // Locked until the commit, so a concurrent archive, currency change or delete of an account waits for the
        // insert. The same-account check in validate needs no lookup, so equal ids lock the account once, harmlessly.
        Map<UUID, Account> accounts = AccountLocks.lock(accountRepository, user.userId(),
                request.fromAccountId(), request.toAccountId());
        String currency = validate("create", null, request, Set.of(), id -> Optional.ofNullable(accounts.get(id)));
        UUID transferId = UuidUtils.uuidV7();
        // Microseconds, as stored (TIMESTAMPTZ), so the response matches a later read.
        Instant now = Instant.now().truncatedTo(ChronoUnit.MICROS);
        Transaction out = leg(UuidUtils.uuidV7(), transferId, user.userId(), request.fromAccountId(),
                request.amount().negate(), currency, request, now);
        Transaction in = leg(UuidUtils.uuidV7(), transferId, user.userId(), request.toAccountId(),
                request.amount(), currency, request, now);
        transactionRepository.save(out);
        transactionRepository.save(in);
        new BalanceChanges().add(out).add(in).applyTo(accountRepository, user.userId());
        log.info("Transfer created: id={}, from={}, to={}, status={}, postDate={}",
                transferId, out.getAccountId(), in.getAccountId(), out.getStatus(), out.getPostDate());
        return TransferResponse.from(transferId, List.of(out, in));
    }

    /**
     * Updates a transfer of the current user: the balance effect of the old version is reversed and the effect of
     * the new one applied (status, amount and account changes). The accounts (old and new) and then both legs are
     * locked while they are read (see {@link #lock}).
     *
     * <p>A transfer that lost a leg (its account was deleted) cannot be updated (409); it can still be deleted.
     */
    @Transactional
    public TransferResponse update(UUID id, TransferRequest request) {
        CurrentUser user = authFacade.currentUser();
        log.info("Transfer update requested: id={}, from={}, to={}, status={}",
                id, request.fromAccountId(), request.toAccountId(), request.status());
        Locked locked = lock("update", user, id, request.fromAccountId(), request.toAccountId());
        List<Transaction> legs = locked.legs();
        if (legs.isEmpty()) {
            throw rejected("update", id, new NotFoundException("Transfer not found"));
        }
        rejectLoanPayment("update", id, legs);
        if (legs.size() != 2) {
            throw rejected("update", id, new ConflictException(
                    "This transfer is incomplete because one of its accounts was deleted; delete it instead"));
        }
        Transaction oldOut = legs.stream().filter(t -> t.getAmount().signum() < 0).findFirst().orElseThrow();
        Transaction oldIn = legs.stream().filter(t -> t.getAmount().signum() > 0).findFirst().orElseThrow();
        String currency = validate("update", id, request, Set.of(oldOut.getAccountId(), oldIn.getAccountId()),
                accountId -> Optional.ofNullable(locked.accounts().get(accountId)));
        Transaction out = leg(oldOut.getId(), id, user.userId(), request.fromAccountId(),
                request.amount().negate(), currency, request, oldOut.getCreatedAt());
        Transaction in = leg(oldIn.getId(), id, user.userId(), request.toAccountId(),
                request.amount(), currency, request, oldIn.getCreatedAt());
        if (transactionRepository.update(out) == 0 || transactionRepository.update(in) == 0) {
            throw rejected("update", id, new NotFoundException("Transfer not found"));
        }
        new BalanceChanges().reverse(oldOut).reverse(oldIn).add(out).add(in)
                .applyTo(accountRepository, user.userId());
        log.info("Transfer updated: id={}, from={} -> {}, to={} -> {}, status={} -> {}",
                id, oldOut.getAccountId(), out.getAccountId(), oldIn.getAccountId(), in.getAccountId(),
                oldOut.getStatus(), out.getStatus());
        return TransferResponse.from(id, List.of(out, in));
    }

    /**
     * Deletes a transfer of the current user and reverses its balance effect (if POSTED). Idempotent: a missing
     * transfer (or one of another user) is a no-op.
     */
    @Transactional
    public void delete(UUID id) {
        CurrentUser user = authFacade.currentUser();
        log.info("Transfer delete requested: id={}", id);
        List<Transaction> legs = lock("delete", user, id).legs();
        if (legs.isEmpty()) {
            log.info("Transfer delete no-op (not found for user): id={}", id);
            return;
        }
        rejectLoanPayment("delete", id, legs);
        transactionRepository.deleteByTransferIdAndUserId(id, user.userId());
        BalanceChanges changes = new BalanceChanges();
        legs.forEach(changes::reverse);
        changes.applyTo(accountRepository, user.userId());
        log.info("Transfer deleted: id={}, legs={}, status={}", id, legs.size(), legs.getFirst().getStatus());
    }

    /**
     * The legs of a transfer locked together with their accounts (old and new, those found), by id.
     */
    private record Locked(List<Transaction> legs, Map<UUID, Account> accounts) {
    }

    /**
     * Locks the accounts (those of the transfer's legs, read without a lock, and {@code newAccountIds}) in ascending
     * id order, then the legs: deleting an account locks it before its transactions, so the other order could
     * deadlock. No legs when the transfer is missing. A leg that is gone under the lock (its account was deleted
     * meanwhile) needs no lock.
     *
     * @throws ConflictException if a leg moved, between the unlocked read and the locks, to an account that is not
     *                           locked (one already locked, e.g. the request's new account after the same edit
     *                           by someone else, is fine)
     */
    private Locked lock(String operation, CurrentUser user, UUID id, UUID... newAccountIds) {
        List<Transaction> read = transactionRepository.findByTransferIdAndUserId(id, user.userId());
        if (read.isEmpty()) {
            return new Locked(List.of(), Map.of());
        }
        Set<UUID> toLock = new HashSet<>(accountIds(read));
        // Arrays.asList, not List.of: AccountLocks skips null ids, List.of would throw.
        toLock.addAll(Arrays.asList(newAccountIds));
        Map<UUID, Account> accounts = AccountLocks.lock(accountRepository, user.userId(), toLock);
        List<Transaction> legs = transactionRepository.findByTransferIdAndUserIdForUpdate(id, user.userId());
        // An id that was not found is a deleted account, which can't hold a leg any more.
        if (!toLock.containsAll(accountIds(legs))) {
            throw rejected(operation, id, new ConflictException(
                    "This transfer was changed at the same time; please try again"));
        }
        return new Locked(legs, accounts);
    }

    private static Set<UUID> accountIds(List<Transaction> legs) {
        return legs.stream().map(Transaction::getAccountId).collect(Collectors.toSet());
    }

    /**
     * Checks the accounts (different, both the user's, not loans, not archived unless already used by this transfer,
     * same currency) and the post date rules. Returns the currency of the transfer. {@code accounts} looks up an
     * account of the user by id (an update passes the locked ones).
     */
    private String validate(String operation, UUID transferId, TransferRequest request,
                            Set<UUID> currentAccountIds, Function<UUID, Optional<Account>> accounts) {
        if (request.fromAccountId().equals(request.toAccountId())) {
            throw rejected(operation, transferId,
                    new IllegalArgumentException("Cannot transfer to the same account"));
        }
        Account from = accounts.apply(request.fromAccountId())
                .orElseThrow(() -> rejected(operation, transferId, new NotFoundException("Source account not found")));
        Account to = accounts.apply(request.toAccountId())
                .orElseThrow(() -> rejected(operation, transferId,
                        new NotFoundException("Destination account not found")));
        if (from.getType() == AccountType.LOAN || to.getType() == AccountType.LOAN) {
            // A loan's balance must follow its loan payments (principal paid, remaining amount).
            throw rejected(operation, transferId, new IllegalArgumentException(
                    "Money moves on a loan only through its loan payments"));
        }
        if (from.isArchived() && !currentAccountIds.contains(from.getId())) {
            throw rejected(operation, transferId,
                    new IllegalArgumentException("Cannot transfer from an archived account"));
        }
        if (to.isArchived() && !currentAccountIds.contains(to.getId())) {
            throw rejected(operation, transferId,
                    new IllegalArgumentException("Cannot transfer to an archived account"));
        }
        if (!from.getCurrency().equalsIgnoreCase(to.getCurrency())) {
            throw rejected(operation, transferId, new IllegalArgumentException(
                    "Transfers between different currencies are not supported ("
                            + from.getCurrency() + " to " + to.getCurrency() + ")"));
        }
        if (request.status() == TransactionStatus.POSTED && request.postDate() == null) {
            throw rejected(operation, transferId,
                    new IllegalArgumentException("Posted date is required when status is POSTED"));
        }
        if (request.status() == TransactionStatus.POSTED && request.postDate().isBefore(request.transactionDate())) {
            throw rejected(operation, transferId,
                    new IllegalArgumentException("Posted date cannot be before the transaction date"));
        }
        return from.getCurrency();
    }

    /**
     * A transfer that pays a loan is changed only together with its loan payment.
     */
    private static void rejectLoanPayment(String operation, UUID transferId, List<Transaction> legs) {
        if (legs.stream().anyMatch(t -> t.getLoanPaymentId() != null)) {
            throw rejected(operation, transferId, new ConflictException(
                    "This transfer is part of a loan payment; edit or delete the loan payment instead"));
        }
    }

    private static <E extends RuntimeException> E rejected(String operation, UUID transferId, E ex) {
        log.warn("Transfer {} rejected: id={}: {}", operation, transferId, ex.getMessage());
        return ex;
    }

    /**
     * Builds one leg. A PENDING transfer never keeps a post date.
     */
    private static Transaction leg(UUID id, UUID transferId, UUID userId, UUID accountId, BigDecimal amount,
                                   String currency, TransferRequest request, Instant createdAt) {
        return Transaction.builder()
                .id(id)
                .userId(userId)
                .accountId(accountId)
                .transactionDate(request.transactionDate())
                .postDate(request.status() == TransactionStatus.POSTED ? request.postDate() : null)
                .amount(amount)
                .currency(currency)
                .description(StringUtils.trimToNull(request.description()))
                .status(request.status())
                .createdAt(createdAt)
                .transferId(transferId)
                .build();
    }
}
