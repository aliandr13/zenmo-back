package com.github.aliandr13.zenmo.service;

import com.github.aliandr13.zenmo.account.Account;
import com.github.aliandr13.zenmo.account.AccountColumn;
import com.github.aliandr13.zenmo.account.AccountType;
import com.github.aliandr13.zenmo.account.dto.AccountPatchRequest;
import com.github.aliandr13.zenmo.account.dto.AccountRequest;
import com.github.aliandr13.zenmo.account.dto.AccountResponse;
import com.github.aliandr13.zenmo.common.ConflictException;
import com.github.aliandr13.zenmo.common.NotFoundException;
import com.github.aliandr13.zenmo.repository.AccountRepository;
import com.github.aliandr13.zenmo.security.AuthFacade;
import com.github.aliandr13.zenmo.security.CurrentUser;
import com.github.aliandr13.zenmo.statement.CreditCycle;
import com.github.aliandr13.zenmo.statement.PaidStatement;
import com.github.aliandr13.zenmo.statement.StatementRepository;
import com.github.aliandr13.zenmo.statement.dto.StatementResponse;
import com.github.aliandr13.zenmo.transaction.TransactionRepository;
import com.github.aliandr13.zenmo.utils.StringUtils;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Application service for account operations.
 */
@Slf4j
@Service
public class AccountService {

    private static final String DUPLICATE_NAME = "Account with this name and type already exists";

    private final AccountRepository accountRepository;
    private final TransactionRepository transactionRepository;
    private final StatementRepository statementRepository;
    private final AuthFacade authFacade;
    private final Clock clock;

    /**
     * Constructor.
     */
    public AccountService(AccountRepository accountRepository, TransactionRepository transactionRepository,
                          StatementRepository statementRepository, AuthFacade authFacade, Clock clock) {
        this.accountRepository = accountRepository;
        this.transactionRepository = transactionRepository;
        this.statementRepository = statementRepository;
        this.authFacade = authFacade;
        this.clock = clock;
    }

    /**
     * Returns all accounts for the current user.
     */
    @Transactional(readOnly = true)
    public List<AccountResponse> list() {
        CurrentUser user = authFacade.currentUser();
        Map<UUID, BigDecimal> pending = transactionRepository.sumPendingByAccountForUserId(user.userId());
        Map<UUID, PaidStatement> statements = statementRepository.findLatestByUserId(user.userId());
        LocalDate today = LocalDate.now(clock);
        return accountRepository.findByUserIdOrderByCreatedDesc(user.userId())
                .stream()
                .map(a -> response(a, pending.getOrDefault(a.getId(), BigDecimal.ZERO), statements.get(a.getId()),
                        today))
                .toList();
    }

    /**
     * Returns a single account by id for the current user.
     */
    @Transactional(readOnly = true)
    public AccountResponse get(UUID id) {
        CurrentUser user = authFacade.currentUser();
        Account account = accountRepository.findByIdAndUserId(id, user.userId())
                .orElseThrow(() -> new NotFoundException("Account not found"));
        return response(user, account);
    }

    /**
     * Creates a new account for the current user. The name is trimmed before saving; a name and type the user already
     * has (case-insensitive, enforced by the database) is rejected with a {@link ConflictException}.
     */
    @Transactional
    public AccountResponse create(AccountRequest request) {
        CurrentUser user = authFacade.currentUser();
        log.info("Account create requested: type={}, currency={}", request.type(), request.currency());
        CreditSchedule schedule = creditSchedule("create", null, request.type(), request.paymentDueDay(),
                request.closingDay());
        Account account = Account.builder()
                .id(UUID.randomUUID())
                .userId(user.userId())
                .name(StringUtils.trimToEmpty(request.name()))
                .type(request.type())
                .currency(request.currency())
                .creditLimit(request.creditLimit())
                .currentBalance(
                        request.currentBalance() != null ? request.currentBalance() : BigDecimal.ZERO)
                .paymentDueDay(schedule.paymentDueDay())
                .closingDay(schedule.closingDay())
                .archived(false)
                .createdAt(Instant.now().truncatedTo(ChronoUnit.MICROS)) // as stored (TIMESTAMPTZ)
                .build();
        try {
            accountRepository.save(account);
        } catch (DuplicateKeyException e) {
            throw rejected("create", null, new ConflictException(DUPLICATE_NAME, e));
        }
        log.info("Account created: id={}, type={}, currency={}", account.getId(), account.getType(),
                account.getCurrency());
        // A new account has no transactions or statements yet.
        return response(account, BigDecimal.ZERO, null, LocalDate.now(clock));
    }

    /**
     * Partially updates an account of the current user ({@code PATCH}): a {@code null} field of the request keeps the
     * stored value. The name is trimmed and checked for duplicates like on {@link #create}. The merged account must be
     * valid as a whole (e.g. switching to CREDIT needs both statement days, given now or already stored); leaving
     * CREDIT clears the days and, unless a new one is given, the credit limit.
     *
     * <p>Only the columns whose value really changes are written, in one {@code UPDATE}; a request that changes nothing
     * writes nothing. The row is locked while it is read, so a POSTED transaction that changes the balance at the same
     * moment waits and is applied on top of the update.
     */
    @Transactional
    public AccountResponse update(UUID id, AccountPatchRequest request) {
        CurrentUser user = authFacade.currentUser();
        log.info("Account update requested: id={}", id);
        Account existing = accountRepository.findByIdAndUserIdForUpdate(id, user.userId())
                .orElseThrow(() -> rejected("update", id, new NotFoundException("Account not found")));
        Account merged = merge(id, existing, request);
        Map<AccountColumn, Object> changes = changedColumns(existing, merged);
        if (changes.isEmpty()) {
            log.info("Account update done: id={}, nothing changed", id);
            return response(user, existing);
        }
        int updated;
        try {
            updated = accountRepository.updateColumns(id, user.userId(), changes);
        } catch (DuplicateKeyException e) {
            throw rejected("update", id, new ConflictException(DUPLICATE_NAME, e));
        }
        if (updated == 0) {
            throw rejected("update", id, new NotFoundException("Account not found"));
        }
        log.info("Account updated: id={}, changed={}", id, changes.keySet());
        return response(user, merged);
    }

    /** Applies the non-null fields of {@code request} to {@code existing} and validates the result. */
    private static Account merge(UUID id, Account existing, AccountPatchRequest request) {
        AccountType type = request.type() != null ? request.type() : existing.getType();
        CreditSchedule schedule = creditSchedule("update", id, type,
                request.paymentDueDay() != null ? request.paymentDueDay() : existing.getPaymentDueDay(),
                request.closingDay() != null ? request.closingDay() : existing.getClosingDay());
        boolean leavesCredit = existing.getType() == AccountType.CREDIT && type != AccountType.CREDIT;
        BigDecimal creditLimit = request.creditLimit() != null ? request.creditLimit()
                : leavesCredit ? null : existing.getCreditLimit();
        String name = existing.getName();
        if (request.name() != null) {
            name = StringUtils.trimToEmpty(request.name());
            if (name.isEmpty()) {
                throw rejected("update", id, new IllegalArgumentException("Account name must not be blank"));
            }
        }
        return existing.toBuilder()
                .name(name)
                .type(type)
                .currency(request.currency() != null ? request.currency() : existing.getCurrency())
                .creditLimit(creditLimit)
                .currentBalance(request.currentBalance() != null
                        ? request.currentBalance() : existing.getCurrentBalance())
                .paymentDueDay(schedule.paymentDueDay())
                .closingDay(schedule.closingDay())
                .build();
    }

    /** The columns whose value differs between {@code before} and {@code after}, with the new values. */
    static Map<AccountColumn, Object> changedColumns(Account before, Account after) {
        Map<AccountColumn, Object> changes = new EnumMap<>(AccountColumn.class);
        putIfChanged(changes, AccountColumn.NAME, before.getName(), after.getName());
        putIfChanged(changes, AccountColumn.TYPE, before.getType(), after.getType());
        putIfChanged(changes, AccountColumn.CURRENCY, before.getCurrency(), after.getCurrency());
        putIfChanged(changes, AccountColumn.CREDIT_LIMIT, before.getCreditLimit(), after.getCreditLimit());
        putIfChanged(changes, AccountColumn.CURRENT_BALANCE, before.getCurrentBalance(), after.getCurrentBalance());
        putIfChanged(changes, AccountColumn.PAYMENT_DUE_DAY, before.getPaymentDueDay(), after.getPaymentDueDay());
        putIfChanged(changes, AccountColumn.CLOSING_DAY, before.getClosingDay(), after.getClosingDay());
        return changes;
    }

    /** Puts {@code after} if it differs from {@code before}; amounts are compared by value (100 equals 100.00). */
    private static void putIfChanged(Map<AccountColumn, Object> changes, AccountColumn column, Object before,
                                     Object after) {
        boolean same = before instanceof BigDecimal b && after instanceof BigDecimal a
                ? b.compareTo(a) == 0
                : Objects.equals(before, after);
        if (!same) {
            changes.put(column, after);
        }
    }

    /**
     * Deletes an account by id for the current user. Idempotent: a missing account (or one of another user) is a
     * no-op, not an error.
     */
    @Transactional
    public void delete(UUID id) {
        CurrentUser user = authFacade.currentUser();
        log.info("Account delete requested: id={}", id);
        int deleted = accountRepository.deleteByIdAndUserId(id, user.userId());
        // deleted = 0: missing or another user's account (idempotent no-op).
        log.info("Account delete done: id={}, deleted={}", id, deleted);
    }

    /** The response for one stored account: reads its pending total and latest statement. */
    private AccountResponse response(CurrentUser user, Account account) {
        BigDecimal pending = transactionRepository.sumPendingByUserIdAndAccountId(user.userId(), account.getId());
        PaidStatement latest = account.getType() == AccountType.CREDIT
                ? statementRepository.findLatestByUserIdAndAccountId(user.userId(), account.getId()).orElse(null)
                : null;
        return response(account, pending, latest, LocalDate.now(clock));
    }

    /**
     * Builds the response; statements are shown for credit cards only (a card changed to another type keeps its
     * statements, but they are not shown).
     */
    static AccountResponse response(Account account, BigDecimal pending, PaidStatement latest, LocalDate today) {
        if (account.getType() != AccountType.CREDIT) {
            return AccountResponse.from(account, pending, null, false);
        }
        StatementResponse last = latest != null ? StatementResponse.from(latest, today) : null;
        boolean missing = last == null
                || last.closingDate().isBefore(CreditCycle.lastClosingDate(account.getClosingDay(), today));
        return AccountResponse.from(account, pending, last, missing);
    }

    private record CreditSchedule(Integer paymentDueDay, Integer closingDay) {
    }

    /** {@link #resolveCreditSchedule}; an invalid schedule is logged as a rejection. */
    private static CreditSchedule creditSchedule(String operation, UUID id, AccountType type, Integer paymentDueDay,
                                                 Integer closingDay) {
        try {
            return resolveCreditSchedule(type, paymentDueDay, closingDay);
        } catch (IllegalArgumentException e) {
            throw rejected(operation, id, e);
        }
    }

    private static <E extends RuntimeException> E rejected(String operation, UUID id, E ex) {
        log.warn("Account {} rejected: id={}: {}", operation, id, ex.getMessage());
        return ex;
    }

    /**
     * Non-CREDIT accounts must not persist statement-cycle days (DB check constraints).
     * CREDIT accounts require both fields in 1..31.
     */
    private static CreditSchedule resolveCreditSchedule(
            AccountType type, Integer paymentDueDay, Integer closingDay) {
        if (type != AccountType.CREDIT) {
            return new CreditSchedule(null, null);
        }
        if (paymentDueDay == null || closingDay == null) {
            throw new IllegalArgumentException(
                    "CREDIT accounts require paymentDueDay and closingDay (each between 1 and 31)");
        }
        if (paymentDueDay < 1
                || paymentDueDay > 31
                || closingDay < 1
                || closingDay > 31) {
            throw new IllegalArgumentException("paymentDueDay and closingDay must be between 1 and 31");
        }
        return new CreditSchedule(paymentDueDay, closingDay);
    }
}
