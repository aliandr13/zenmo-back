package com.github.aliandr13.zenmo.loan;

import com.github.aliandr13.zenmo.account.Account;
import com.github.aliandr13.zenmo.account.AccountType;
import com.github.aliandr13.zenmo.common.ConflictException;
import com.github.aliandr13.zenmo.common.NotFoundException;
import com.github.aliandr13.zenmo.loan.dto.LoanPaymentRequest;
import com.github.aliandr13.zenmo.loan.dto.LoanPaymentResponse;
import com.github.aliandr13.zenmo.repository.AccountRepository;
import com.github.aliandr13.zenmo.repository.CategoryRepository;
import com.github.aliandr13.zenmo.security.AuthFacade;
import com.github.aliandr13.zenmo.security.CurrentUser;
import com.github.aliandr13.zenmo.transaction.BalanceChanges;
import com.github.aliandr13.zenmo.transaction.Transaction;
import com.github.aliandr13.zenmo.transaction.TransactionRepository;
import com.github.aliandr13.zenmo.transaction.TransactionStatus;
import com.github.aliandr13.zenmo.utils.UuidUtils;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.SortedSet;
import java.util.TreeSet;
import java.util.UUID;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Application service for the payments of a loan (an account of type {@link AccountType#LOAN}).
 *
 * <p>A payment of {@code total} with {@code interest} is stored as a {@code loan_payments} row plus transactions that
 * carry its id: either a transfer of the total from the paying account to the loan, or (without a paying account) one
 * positive transaction on the loan; plus, when interest &gt; 0, a negative interest transaction on the loan. So a
 * POSTED payment lowers the loan's debt by the principal only. All parts share the payment's status and dates and are
 * changed only through this service: an edit deletes the old parts and creates new ones.
 *
 * <p>Writes lock the accounts involved first, in ascending id order (the order {@link BalanceChanges} uses), and only
 * then the payment row and its transactions. That is the order of an account delete too (the account row, then its
 * transactions by cascade), so the two can't deadlock; and since every write locks the loan, the check that payments
 * don't exceed the loan amount sees no concurrent payment. An edit or delete learns the paying account from an
 * unlocked read of the payment's transactions; if a concurrent edit changed it before the locks were taken, the
 * request is rejected (409, try again) rather than touching an account it didn't lock first.
 */
@Slf4j
@Service
public class LoanPaymentService {

    private static final String ACCOUNT_NOT_FOUND = "Account not found";
    private static final String PAYMENT_NOT_FOUND = "Loan payment not found";
    private static final String PAYMENT_DESCRIPTION = "Loan payment";
    private static final String INTEREST_DESCRIPTION = "Loan interest";
    private static final BigDecimal HUNDRED = BigDecimal.valueOf(100);

    private final LoanPaymentRepository loanPaymentRepository;
    private final TransactionRepository transactionRepository;
    private final AccountRepository accountRepository;
    private final CategoryRepository categoryRepository;
    private final AuthFacade authFacade;

    /**
     * Constructor.
     */
    public LoanPaymentService(LoanPaymentRepository loanPaymentRepository,
                              TransactionRepository transactionRepository, AccountRepository accountRepository,
                              CategoryRepository categoryRepository, AuthFacade authFacade) {
        this.loanPaymentRepository = loanPaymentRepository;
        this.transactionRepository = transactionRepository;
        this.accountRepository = accountRepository;
        this.categoryRepository = categoryRepository;
        this.authFacade = authFacade;
    }

    /**
     * Returns the payment history of a loan of the current user, newest first, with the remaining amount and paid
     * percentage after each payment.
     */
    @Transactional(readOnly = true)
    public List<LoanPaymentResponse> list(UUID accountId) {
        CurrentUser user = authFacade.currentUser();
        Account loan = accountRepository.findByIdAndUserId(accountId, user.userId())
                .orElseThrow(() -> new NotFoundException(ACCOUNT_NOT_FOUND));
        requireLoan("list", null, loan);
        return history(loanPaymentRepository.findByUserIdAndAccountId(user.userId(), accountId),
                loan.getLoanAmount());
    }

    /**
     * Records a payment of a loan of the current user (see the class comment for what is stored).
     */
    @Transactional
    public LoanPaymentResponse create(UUID accountId, LoanPaymentRequest request) {
        CurrentUser user = authFacade.currentUser();
        log.info("Loan payment create requested: account={}, from={}, status={}",
                accountId, request.fromAccountId(), request.status());
        Map<UUID, Account> accounts = lockAccounts(user, accountId, request.fromAccountId(), null);
        Account loan = loanOf("create", null, accounts, accountId);
        if (loan.isArchived()) {
            throw rejected("create", null, new IllegalArgumentException("Cannot add a payment to an archived loan"));
        }
        validate("create", null, request, loan, accounts, null, user);
        Instant now = Instant.now().truncatedTo(ChronoUnit.MICROS); // as stored (TIMESTAMPTZ)
        LoanPayment payment = toPayment(UuidUtils.uuidV7(), user.userId(), accountId, request, now);
        loanPaymentRepository.save(payment);
        List<Transaction> parts = parts(payment, request, loan.getCurrency());
        BalanceChanges changes = new BalanceChanges();
        for (Transaction part : parts) {
            transactionRepository.save(part);
            changes.add(part);
        }
        changes.applyTo(accountRepository, user.userId());
        log.info("Loan payment created: id={}, account={}, from={}, status={}, parts={}",
                payment.getId(), accountId, request.fromAccountId(), payment.getStatus(), parts.size());
        return find(user, loan, payment.getId());
    }

    /**
     * Replaces a payment of a loan of the current user: its old transactions are deleted (their balance effect
     * reversed) and new ones created from the request. A payment whose paying account was deleted can't be updated
     * (409); it can still be deleted.
     */
    @Transactional
    public LoanPaymentResponse update(UUID accountId, UUID id, LoanPaymentRequest request) {
        CurrentUser user = authFacade.currentUser();
        log.info("Loan payment update requested: id={}, account={}, from={}, status={}",
                id, accountId, request.fromAccountId(), request.status());
        Locked locked = lockPayment("update", user, accountId, id, request.fromAccountId())
                .orElseThrow(() -> rejected("update", id, new NotFoundException(PAYMENT_NOT_FOUND)));
        LoanPayment existing = locked.payment();
        List<Transaction> oldParts = locked.parts();
        UUID oldFrom = locked.from();
        if (oldFrom == null && oldParts.stream().anyMatch(t -> t.getTransferId() != null)) {
            throw rejected("update", id, new ConflictException(
                    "This loan payment is incomplete because the account it was paid from was deleted; "
                            + "delete it instead"));
        }
        Map<UUID, Account> accounts = locked.accounts();
        Account loan = loanOf("update", id, accounts, accountId);
        validate("update", id, request, loan, accounts, oldFrom, user);
        LoanPayment updated = toPayment(id, user.userId(), accountId, request, existing.getCreatedAt());
        transactionRepository.deleteByLoanPaymentIdAndUserId(id, user.userId());
        if (loanPaymentRepository.update(updated) == 0) {
            throw rejected("update", id, new NotFoundException(PAYMENT_NOT_FOUND));
        }
        BalanceChanges changes = new BalanceChanges();
        oldParts.forEach(changes::reverse);
        for (Transaction part : parts(updated, request, loan.getCurrency())) {
            transactionRepository.save(part);
            changes.add(part);
        }
        changes.applyTo(accountRepository, user.userId());
        log.info("Loan payment updated: id={}, from={} -> {}, status={} -> {}",
                id, oldFrom, request.fromAccountId(), existing.getStatus(), updated.getStatus());
        return find(user, loan, id);
    }

    /**
     * Deletes a payment of a loan of the current user with all its transactions and reverses their balance effect.
     * Idempotent: a missing payment (or one of another user or loan) is a no-op.
     */
    @Transactional
    public void delete(UUID accountId, UUID id) {
        CurrentUser user = authFacade.currentUser();
        log.info("Loan payment delete requested: id={}, account={}", id, accountId);
        Optional<Locked> found = lockPayment("delete", user, accountId, id, null);
        if (found.isEmpty()) {
            log.info("Loan payment delete no-op (not found for user and account): id={}", id);
            return;
        }
        List<Transaction> parts = found.get().parts();
        transactionRepository.deleteByLoanPaymentIdAndUserId(id, user.userId());
        loanPaymentRepository.deleteByIdAndUserId(id, user.userId());
        BalanceChanges changes = new BalanceChanges();
        parts.forEach(changes::reverse);
        changes.applyTo(accountRepository, user.userId());
        log.info("Loan payment deleted: id={}, parts={}, status={}",
                id, parts.size(), found.get().payment().getStatus());
    }

    /**
     * Builds the history rows, newest first, from the payments oldest first: the running principal gives the
     * remaining amount and the paid percentage after each payment.
     */
    static List<LoanPaymentResponse> history(List<LoanPayment> oldestFirst, BigDecimal loanAmount) {
        List<LoanPaymentResponse> rows = new ArrayList<>(oldestFirst.size());
        BigDecimal paid = BigDecimal.ZERO;
        for (LoanPayment p : oldestFirst) {
            paid = paid.add(p.principal());
            BigDecimal percent = paid.multiply(HUNDRED).divide(loanAmount, 2, RoundingMode.HALF_UP);
            rows.add(LoanPaymentResponse.from(p, loanAmount.subtract(paid), percent));
        }
        return rows.reversed();
    }

    /** A payment locked with its transactions and accounts; {@code from} is the paying account, if any. */
    private record Locked(LoanPayment payment, List<Transaction> parts, UUID from, Map<UUID, Account> accounts) {
    }

    /**
     * Locks the accounts (the loan, {@code newFrom} and the payment's current paying account, read without a lock),
     * then the payment row and its transactions. Empty when the payment is missing or belongs to another loan.
     *
     * @throws ConflictException if the paying account changed between the unlocked read and the locks
     */
    private Optional<Locked> lockPayment(String operation, CurrentUser user, UUID accountId, UUID id,
                                         UUID newFrom) {
        UUID from = fromAccount(transactionRepository.findByLoanPaymentIdAndUserId(id, user.userId()));
        Map<UUID, Account> accounts = lockAccounts(user, accountId, newFrom, from);
        Optional<LoanPayment> payment = loanPaymentRepository.findByIdAndUserIdForUpdate(id, user.userId())
                .filter(p -> p.getAccountId().equals(accountId));
        if (payment.isEmpty()) {
            return Optional.empty();
        }
        List<Transaction> parts = transactionRepository.findByLoanPaymentIdAndUserIdForUpdate(id, user.userId());
        UUID lockedFrom = fromAccount(parts);
        // null: the paying account was deleted meanwhile, which needs no lock.
        if (lockedFrom != null && !lockedFrom.equals(from)) {
            throw rejected(operation, id, new ConflictException(
                    "This loan payment was changed at the same time; please try again"));
        }
        return Optional.of(new Locked(payment.get(), parts, lockedFrom, accounts));
    }

    private LoanPaymentResponse find(CurrentUser user, Account loan, UUID id) {
        return history(loanPaymentRepository.findByUserIdAndAccountId(user.userId(), loan.getId()),
                loan.getLoanAmount()).stream()
                .filter(r -> r.id().equals(id))
                .findFirst()
                .orElseThrow(() -> new NotFoundException(PAYMENT_NOT_FOUND));
    }

    /**
     * Locks the given accounts of the user ({@code null}s skipped) in ascending id order and returns those found.
     */
    private Map<UUID, Account> lockAccounts(CurrentUser user, UUID... ids) {
        SortedSet<UUID> sorted = new TreeSet<>();
        for (UUID id : ids) {
            if (id != null) {
                sorted.add(id);
            }
        }
        Map<UUID, Account> accounts = new HashMap<>();
        for (UUID id : sorted) {
            accountRepository.findByIdAndUserIdForUpdate(id, user.userId()).ifPresent(a -> accounts.put(id, a));
        }
        return accounts;
    }

    private static Account loanOf(String operation, UUID id, Map<UUID, Account> accounts, UUID accountId) {
        Account loan = accounts.get(accountId);
        if (loan == null) {
            throw rejected(operation, id, new NotFoundException(ACCOUNT_NOT_FOUND));
        }
        requireLoan(operation, id, loan);
        return loan;
    }

    private static void requireLoan(String operation, UUID id, Account account) {
        if (account.getType() != AccountType.LOAN) {
            throw rejected(operation, id, new IllegalArgumentException("Account is not a loan"));
        }
    }

    /**
     * Checks the request against the loan: interest within the total, status and dates, the paying account (the
     * user's, not a loan, not archived unless the payment already uses it, same currency), the interest category,
     * and that the principal of all payments stays within the loan amount.
     */
    private void validate(String operation, UUID id, LoanPaymentRequest request, Account loan,
                          Map<UUID, Account> accounts, UUID currentFrom, CurrentUser user) {
        if (request.interest().compareTo(request.total()) > 0) {
            throw rejected(operation, id, new IllegalArgumentException("Interest cannot be more than the total"));
        }
        if (request.status() == TransactionStatus.POSTED && request.postDate() == null) {
            throw rejected(operation, id,
                    new IllegalArgumentException("Posted date is required when status is POSTED"));
        }
        if (request.status() == TransactionStatus.POSTED && request.postDate().isBefore(request.paymentDate())) {
            throw rejected(operation, id,
                    new IllegalArgumentException("Posted date cannot be before the payment date"));
        }
        if (request.paymentDate().isBefore(loan.getLoanStartDate())) {
            throw rejected(operation, id, new IllegalArgumentException(
                    "Payment date cannot be before the loan start date " + loan.getLoanStartDate()));
        }
        if (request.fromAccountId() != null) {
            validateFrom(operation, id, request.fromAccountId(), loan, accounts, currentFrom);
        }
        if (request.interestCategoryId() != null
                && !categoryRepository.existsByIdAndUserId(request.interestCategoryId(), user.userId())) {
            throw rejected(operation, id, new NotFoundException("Category not found"));
        }
        BigDecimal principal = request.total().subtract(request.interest());
        BigDecimal remaining = loan.getLoanAmount()
                .subtract(loanPaymentRepository.sumPrincipal(user.userId(), loan.getId(), id));
        if (principal.compareTo(remaining) > 0) {
            throw rejected(operation, id, new IllegalArgumentException(
                    "Principal " + principal + " is more than the remaining loan amount " + remaining));
        }
    }

    private static void validateFrom(String operation, UUID id, UUID fromId, Account loan,
                                     Map<UUID, Account> accounts, UUID currentFrom) {
        if (fromId.equals(loan.getId())) {
            throw rejected(operation, id, new IllegalArgumentException("Cannot pay a loan from itself"));
        }
        Account from = accounts.get(fromId);
        if (from == null) {
            throw rejected(operation, id, new NotFoundException("Source account not found"));
        }
        if (from.getType() == AccountType.LOAN) {
            // It would raise that loan's debt outside its own payment history.
            throw rejected(operation, id, new IllegalArgumentException("Cannot pay a loan from another loan"));
        }
        if (from.isArchived() && !fromId.equals(currentFrom)) {
            throw rejected(operation, id, new IllegalArgumentException("Cannot pay from an archived account"));
        }
        if (!from.getCurrency().equalsIgnoreCase(loan.getCurrency())) {
            throw rejected(operation, id, new IllegalArgumentException(
                    "Payments between different currencies are not supported ("
                            + from.getCurrency() + " to " + loan.getCurrency() + ")"));
        }
    }

    /** The account of the outgoing transfer leg, or {@code null} (no transfer, or its account was deleted). */
    private static UUID fromAccount(List<Transaction> parts) {
        return parts.stream()
                .filter(t -> t.getTransferId() != null && t.getAmount().signum() < 0)
                .map(Transaction::getAccountId)
                .findFirst()
                .orElse(null);
    }

    /** A PENDING payment never keeps a post date. */
    private static LoanPayment toPayment(UUID id, UUID userId, UUID accountId, LoanPaymentRequest request,
                                         Instant createdAt) {
        return LoanPayment.builder()
                .id(id)
                .userId(userId)
                .accountId(accountId)
                .paymentDate(request.paymentDate())
                .postDate(request.status() == TransactionStatus.POSTED ? request.postDate() : null)
                .status(request.status())
                .total(request.total())
                .interest(request.interest())
                .createdAt(createdAt)
                .build();
    }

    /**
     * The transactions of a payment: the total into the loan (a transfer from the paying account, or one transaction
     * on the loan), and the interest out of it when it is not zero.
     */
    static List<Transaction> parts(LoanPayment payment, LoanPaymentRequest request, String currency) {
        List<Transaction> parts = new ArrayList<>(3);
        if (request.fromAccountId() != null) {
            UUID transferId = UuidUtils.uuidV7();
            parts.add(part(payment, request.fromAccountId(), payment.getTotal().negate(), currency, transferId,
                    null, PAYMENT_DESCRIPTION));
            parts.add(part(payment, payment.getAccountId(), payment.getTotal(), currency, transferId, null,
                    PAYMENT_DESCRIPTION));
        } else {
            parts.add(part(payment, payment.getAccountId(), payment.getTotal(), currency, null, null,
                    PAYMENT_DESCRIPTION));
        }
        if (payment.getInterest().signum() > 0) {
            parts.add(part(payment, payment.getAccountId(), payment.getInterest().negate(), currency, null,
                    request.interestCategoryId(), INTEREST_DESCRIPTION));
        }
        return parts;
    }

    private static Transaction part(LoanPayment payment, UUID accountId, BigDecimal amount, String currency,
                                    UUID transferId, UUID categoryId, String description) {
        return Transaction.builder()
                .id(UuidUtils.uuidV7())
                .userId(payment.getUserId())
                .accountId(accountId)
                .categoryId(categoryId)
                .transactionDate(payment.getPaymentDate())
                .postDate(payment.getPostDate())
                .amount(amount)
                .currency(currency)
                .description(description)
                .status(payment.getStatus())
                .createdAt(payment.getCreatedAt())
                .transferId(transferId)
                .loanPaymentId(Objects.requireNonNull(payment.getId()))
                .build();
    }

    private static <E extends RuntimeException> E rejected(String operation, UUID id, E ex) {
        log.warn("Loan payment {} rejected: id={}: {}", operation, id, ex.getMessage());
        return ex;
    }
}
