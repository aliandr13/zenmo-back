package com.github.aliandr13.zenmo.statement;

import com.github.aliandr13.zenmo.account.Account;
import com.github.aliandr13.zenmo.account.AccountType;
import com.github.aliandr13.zenmo.common.ConflictException;
import com.github.aliandr13.zenmo.common.NotFoundException;
import com.github.aliandr13.zenmo.repository.AccountRepository;
import com.github.aliandr13.zenmo.security.AuthFacade;
import com.github.aliandr13.zenmo.security.CurrentUser;
import com.github.aliandr13.zenmo.statement.dto.StatementRequest;
import com.github.aliandr13.zenmo.statement.dto.StatementResponse;
import com.github.aliandr13.zenmo.statement.dto.StatementSuggestion;
import com.github.aliandr13.zenmo.transaction.TransactionRepository;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.UUID;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Application service for the statements of credit card accounts. A statement is the balance billed when a period
 * closed; what is left to pay is computed from the card's POSTED credits (see {@link PaidStatement}), never stored.
 */
@Slf4j
@Service
public class StatementService {

    private static final String ACCOUNT_NOT_FOUND = "Account not found";
    private static final String STATEMENT_NOT_FOUND = "Statement not found";
    private static final String DUPLICATE_CLOSING_DATE =
            "A statement with this closing date already exists for this account";

    private final StatementRepository statementRepository;
    private final AccountRepository accountRepository;
    private final TransactionRepository transactionRepository;
    private final AuthFacade authFacade;
    private final Clock clock;

    /**
     * Constructor.
     */
    public StatementService(StatementRepository statementRepository, AccountRepository accountRepository,
                            TransactionRepository transactionRepository, AuthFacade authFacade, Clock clock) {
        this.statementRepository = statementRepository;
        this.accountRepository = accountRepository;
        this.transactionRepository = transactionRepository;
        this.authFacade = authFacade;
        this.clock = clock;
    }

    /**
     * Returns the statements of an account of the current user, newest closing date first.
     */
    @Transactional(readOnly = true)
    public List<StatementResponse> list(UUID accountId) {
        CurrentUser user = authFacade.currentUser();
        accountRepository.findByIdAndUserId(accountId, user.userId())
                .orElseThrow(() -> new NotFoundException(ACCOUNT_NOT_FOUND));
        LocalDate today = LocalDate.now(clock);
        return statementRepository.findByUserIdAndAccountId(user.userId(), accountId).stream()
                .map(ps -> StatementResponse.from(ps, today))
                .toList();
    }

    /**
     * Returns a prefilled statement of a credit card for {@code closingDate}, or, when it is {@code null}, for the
     * most recent closing date before today. The due date is the first payment due day after the closing date; the
     * balance is the card's balance at the end of the closing date, positive when owed. A closing date in the future
     * is rejected, as when saving a statement.
     */
    @Transactional(readOnly = true)
    public StatementSuggestion suggest(UUID accountId, LocalDate closingDate) {
        CurrentUser user = authFacade.currentUser();
        Account card = requireCreditCard("suggest", user, accountId);
        LocalDate today = LocalDate.now(clock);
        LocalDate closing = closingDate;
        if (closing == null) {
            closing = CreditCycle.lastClosingDate(card.getClosingDay(), today);
        } else {
            requireNotInFuture("suggest", null, closing, today);
        }
        BigDecimal postedAfter = transactionRepository.sumPostedAfterByUserIdAndAccountId(
                user.userId(), accountId, closing);
        // A card's balance is negative when owed; a statement balance is positive when owed.
        BigDecimal balance = card.getCurrentBalance().subtract(postedAfter).negate();
        return new StatementSuggestion(closing, CreditCycle.dueDateAfter(card.getPaymentDueDay(), closing), balance);
    }

    /**
     * Adds a statement to a credit card of the current user. A second statement with the same closing date is rejected
     * with a {@link ConflictException}.
     */
    @Transactional
    public StatementResponse create(UUID accountId, StatementRequest request) {
        CurrentUser user = authFacade.currentUser();
        log.info("Statement create requested: accountId={}, closingDate={}", accountId, request.closingDate());
        requireCreditCard("create", user, accountId);
        validate("create", null, request);
        Statement statement = Statement.builder()
                .id(UUID.randomUUID())
                .userId(user.userId())
                .accountId(accountId)
                .closingDate(request.closingDate())
                .dueDate(request.dueDate())
                .balance(request.balance())
                .createdAt(Instant.now(clock).truncatedTo(ChronoUnit.MICROS)) // as stored (TIMESTAMPTZ)
                .build();
        try {
            statementRepository.save(statement);
        } catch (DuplicateKeyException e) {
            throw rejected("create", null, new ConflictException(DUPLICATE_CLOSING_DATE, e));
        } catch (DataIntegrityViolationException e) {
            // The account was deleted after it was read (FK violation).
            throw rejected("create", null, new NotFoundException(ACCOUNT_NOT_FOUND));
        }
        log.info("Statement created: id={}, accountId={}", statement.getId(), accountId);
        return read(user, accountId, statement.getId());
    }

    /**
     * Replaces the closing date, due date and balance of a statement of the current user.
     */
    @Transactional
    public StatementResponse update(UUID accountId, UUID id, StatementRequest request) {
        CurrentUser user = authFacade.currentUser();
        log.info("Statement update requested: id={}, accountId={}", id, accountId);
        requireCreditCard("update", user, accountId);
        validate("update", id, request);
        Statement statement = Statement.builder()
                .id(id)
                .userId(user.userId())
                .accountId(accountId)
                .closingDate(request.closingDate())
                .dueDate(request.dueDate())
                .balance(request.balance())
                .build();
        int updated;
        try {
            updated = statementRepository.update(statement);
        } catch (DuplicateKeyException e) {
            throw rejected("update", id, new ConflictException(DUPLICATE_CLOSING_DATE, e));
        }
        if (updated == 0) {
            throw rejected("update", id, new NotFoundException(STATEMENT_NOT_FOUND));
        }
        log.info("Statement updated: id={}", id);
        return read(user, accountId, id);
    }

    /**
     * Deletes a statement of the current user. Idempotent: a missing statement (or one of another user) is a no-op.
     */
    @Transactional
    public void delete(UUID accountId, UUID id) {
        CurrentUser user = authFacade.currentUser();
        log.info("Statement delete requested: id={}, accountId={}", id, accountId);
        int deleted = statementRepository.deleteByIdAndUserIdAndAccountId(id, user.userId(), accountId);
        log.info("Statement delete done: id={}, deleted={}", id, deleted);
    }

    private StatementResponse read(CurrentUser user, UUID accountId, UUID id) {
        return statementRepository.findByIdAndUserIdAndAccountId(id, user.userId(), accountId)
                .map(ps -> StatementResponse.from(ps, LocalDate.now(clock)))
                .orElseThrow(() -> new NotFoundException(STATEMENT_NOT_FOUND));
    }

    private Account requireCreditCard(String operation, CurrentUser user, UUID accountId) {
        Account account = accountRepository.findByIdAndUserId(accountId, user.userId())
                .orElseThrow(() -> rejected(operation, null, new NotFoundException(ACCOUNT_NOT_FOUND)));
        if (account.getType() != AccountType.CREDIT) {
            throw rejected(operation, null, new IllegalArgumentException("Only credit accounts have statements"));
        }
        return account;
    }

    private void validate(String operation, UUID id, StatementRequest request) {
        requireNotInFuture(operation, id, request.closingDate(), LocalDate.now(clock));
        if (request.dueDate().isBefore(request.closingDate())) {
            throw rejected(operation, id, new IllegalArgumentException("dueDate must not be before closingDate"));
        }
    }

    private static void requireNotInFuture(String operation, UUID id, LocalDate closingDate, LocalDate today) {
        if (closingDate.isAfter(today)) {
            throw rejected(operation, id, new IllegalArgumentException("closingDate must not be in the future"));
        }
    }

    private static <E extends RuntimeException> E rejected(String operation, UUID id, E ex) {
        log.warn("Statement {} rejected: id={}: {}", operation, id, ex.getMessage());
        return ex;
    }
}
