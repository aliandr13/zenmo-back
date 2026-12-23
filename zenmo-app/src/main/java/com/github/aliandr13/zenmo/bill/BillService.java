package com.github.aliandr13.zenmo.bill;

import com.github.aliandr13.zenmo.account.Account;
import com.github.aliandr13.zenmo.account.AccountType;
import com.github.aliandr13.zenmo.bill.dto.BillRequest;
import com.github.aliandr13.zenmo.bill.dto.BillResponse;
import com.github.aliandr13.zenmo.common.ConflictException;
import com.github.aliandr13.zenmo.common.NotFoundException;
import com.github.aliandr13.zenmo.repository.AccountRepository;
import com.github.aliandr13.zenmo.security.AuthFacade;
import com.github.aliandr13.zenmo.security.CurrentUser;
import com.github.aliandr13.zenmo.utils.StringUtils;
import com.github.aliandr13.zenmo.utils.UuidUtils;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Application service for recurring monthly bills. The paid state and the next due date are computed on read from the
 * linked transactions and "today" of the request's {@link Clock} (see {@link BillCycle#state}).
 */
@Slf4j
@Service
public class BillService {

    private static final String DUPLICATE_NAME = "Bill with this name already exists";
    private static final String BILL_NOT_FOUND = "Bill not found";
    private static final String ACCOUNT_NOT_FOUND = "Account not found";

    private final BillRepository billRepository;
    private final AccountRepository accountRepository;
    private final AuthFacade authFacade;
    private final Clock clock;

    /**
     * Constructor.
     */
    public BillService(BillRepository billRepository, AccountRepository accountRepository, AuthFacade authFacade,
                       Clock clock) {
        this.billRepository = billRepository;
        this.accountRepository = accountRepository;
        this.authFacade = authFacade;
        this.clock = clock;
    }

    /**
     * Returns all bills of the current user, ordered by name, with their paid state (two queries for any number of
     * bills).
     */
    @Transactional(readOnly = true)
    public List<BillResponse> list() {
        CurrentUser user = authFacade.currentUser();
        LocalDate today = LocalDate.now(clock);
        List<Bill> bills = billRepository.findByUserIdOrderByName(user.userId());
        Map<UUID, BillPayments> payments = bills.isEmpty() ? Map.of()
                : billRepository.findPaymentsByUserId(user.userId(), BillCycle.paymentsFrom(today));
        return bills.stream()
                .map(b -> response(b, payments.getOrDefault(b.getId(), BillPayments.NONE), today))
                .toList();
    }

    /**
     * Creates a bill for the current user. The name is trimmed and the currency upper-cased; a name the user already
     * has (case-insensitive, enforced by the database) is rejected with a {@link ConflictException}.
     */
    @Transactional
    public BillResponse create(BillRequest request) {
        CurrentUser user = authFacade.currentUser();
        log.info("Bill create requested: dueDay={}, accountId={}", request.dueDay(), request.accountId());
        Instant now = Instant.now(clock).truncatedTo(ChronoUnit.MICROS); // as stored (TIMESTAMPTZ)
        Bill bill = toBill(UuidUtils.uuidV7(), user.userId(), request, now).toBuilder().trackedSince(now).build();
        checkAccount("create", null, bill, lockAccount(user, bill.getAccountId()), null);
        try {
            billRepository.save(bill);
        } catch (DuplicateKeyException e) {
            throw rejected("create", null, new ConflictException(DUPLICATE_NAME, e));
        }
        log.info("Bill created: id={}", bill.getId());
        return response(bill, BillPayments.NONE, LocalDate.now(clock));
    }

    /**
     * Replaces a bill of the current user (full replace: a {@code null} {@code accountId} clears the paying account).
     * A name another bill of the user has (case-insensitive), or a new currency while transactions in another one are
     * linked to the bill, is rejected with a {@link ConflictException}.
     *
     * <p>The new paying account is share-locked first, then the bill ({@code FOR NO KEY UPDATE}): a transaction being
     * linked to the bill share-locks it, so either that one waits and is checked against the new currency, or this
     * update sees it. Account before bill is the order a transaction create or edit (its account, then the bill) and
     * an account delete (the account, then its bills) take, so neither can deadlock with this update.
     */
    @Transactional
    public BillResponse update(UUID id, BillRequest request) {
        CurrentUser user = authFacade.currentUser();
        log.info("Bill update requested: id={}, dueDay={}, accountId={}", id, request.dueDay(), request.accountId());
        // Locked before the bill, but checked after it: a missing bill is a 404 whatever the account.
        Optional<Account> account = lockAccount(user, request.accountId());
        Bill existing = billRepository.findByIdAndUserIdForUpdate(id, user.userId())
                .orElseThrow(() -> rejected("update", id, new NotFoundException(BILL_NOT_FOUND)));
        // A new due day re-sorts the past payments into other cycles, so a bill paid on time could turn OVERDUE: the
        // tracking restarts, as for a new bill.
        Instant trackedSince = request.dueDay() == existing.getDueDay() ? existing.getTrackedSince()
                : Instant.now(clock).truncatedTo(ChronoUnit.MICROS);
        Bill bill = toBill(id, user.userId(), request, existing.getCreatedAt()).toBuilder()
                .trackedSince(trackedSince)
                .build();
        if (!bill.getCurrency().equalsIgnoreCase(existing.getCurrency())
                && billRepository.existsPaymentWithOtherCurrency(id, user.userId(), bill.getCurrency())) {
            // The paid amount would add up two currencies.
            throw rejected("update", id, new ConflictException("This bill has payments in " + existing.getCurrency()
                    + "; unlink them before changing its currency"));
        }
        checkAccount("update", id, bill, account, existing.getAccountId());
        int updated;
        try {
            updated = billRepository.update(bill);
        } catch (DuplicateKeyException e) {
            throw rejected("update", id, new ConflictException(DUPLICATE_NAME, e));
        }
        if (updated == 0) {
            // Not expected: the row is locked since the read. Kept as the guard every UPDATE here has.
            throw rejected("update", id, new NotFoundException(BILL_NOT_FOUND));
        }
        log.info("Bill updated: id={}", id);
        LocalDate today = LocalDate.now(clock);
        return response(bill, billRepository.findPaymentsByIdAndUserId(id, user.userId(),
                BillCycle.paymentsFrom(today)), today);
    }

    /**
     * Deletes a bill of the current user. Idempotent: a missing bill (or one of another user) is a no-op. Its linked
     * transactions stay, unlinked ({@code ON DELETE SET NULL}).
     *
     * <p>The linked transactions are locked before the bill, the order a transaction edit takes (its row, then the
     * bill {@code FOR SHARE}): deleting the bill first would lock it and then wait for the rows to unlink them, while
     * an edit holding a row waits for the bill, a deadlock (409 instead of 204).
     */
    @Transactional
    public void delete(UUID id) {
        CurrentUser user = authFacade.currentUser();
        log.info("Bill delete requested: id={}", id);
        billRepository.lockPaymentsByIdAndUserId(id, user.userId());
        int deleted = billRepository.deleteByIdAndUserId(id, user.userId());
        log.info("Bill delete done: id={}, deleted={}", id, deleted);
    }

    private BillResponse response(Bill bill, BillPayments payments, LocalDate today) {
        return BillResponse.from(bill, payments, LocalDate.ofInstant(bill.getTrackedSince(), clock.getZone()), today);
    }

    private static Bill toBill(UUID id, UUID userId, BillRequest request, Instant createdAt) {
        return Bill.builder()
                .id(id)
                .userId(userId)
                .name(StringUtils.trimToEmpty(request.name()))
                .dueDay(request.dueDay())
                .expectedAmount(request.expectedAmount().setScale(2)) // as stored (NUMERIC(19, 2))
                .currency(request.currency().toUpperCase(Locale.ROOT))
                .accountId(request.accountId())
                .createdAt(createdAt)
                .build();
    }

    /**
     * Share-locks the paying account of the user (none when {@code accountId} is {@code null}) until the bill is
     * saved, so a concurrent change of the account (currency, archive) or its delete waits: the checks of
     * {@link #checkAccount} still hold when the bill is written, and the FK can't fail. A share lock, not
     * {@code FOR UPDATE}: transactions that reference the account aren't blocked.
     */
    private Optional<Account> lockAccount(CurrentUser user, UUID accountId) {
        return accountId == null ? Optional.empty()
                : accountRepository.findByIdAndUserIdForShare(accountId, user.userId());
    }

    /**
     * Ensures the paying account (if the bill has one) is the user's, not a loan, not archived (unless the bill already
     * uses it), and in the bill's currency. A missing account and one of another user get the same message so account
     * ids of other users are not disclosed.
     *
     * @param locked           the account {@link #lockAccount} found for the bill's account id
     * @param currentAccountId the account the bill uses now ({@code null} on create)
     */
    private void checkAccount(String operation, UUID id, Bill bill, Optional<Account> locked, UUID currentAccountId) {
        if (bill.getAccountId() == null) {
            return;
        }
        Account account = locked
                .orElseThrow(() -> rejected(operation, id, new IllegalArgumentException(ACCOUNT_NOT_FOUND)));
        if (account.getType() == AccountType.LOAN) {
            throw rejected(operation, id, new IllegalArgumentException("A loan cannot pay a bill"));
        }
        if (account.isArchived() && !account.getId().equals(currentAccountId)) {
            throw rejected(operation, id, new IllegalArgumentException("An archived account cannot pay a bill"));
        }
        if (!account.getCurrency().equalsIgnoreCase(bill.getCurrency())) {
            throw rejected(operation, id,
                    new IllegalArgumentException("Bill currency must match the paying account's currency"));
        }
    }

    private static <E extends RuntimeException> E rejected(String operation, UUID id, E ex) {
        log.warn("Bill {} rejected: id={}: {}", operation, id, ex.getMessage());
        return ex;
    }
}
