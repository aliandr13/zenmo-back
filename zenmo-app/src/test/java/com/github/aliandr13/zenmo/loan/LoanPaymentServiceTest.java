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
import com.github.aliandr13.zenmo.transaction.Transaction;
import com.github.aliandr13.zenmo.transaction.TransactionRepository;
import com.github.aliandr13.zenmo.transaction.TransactionStatus;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.willAnswer;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

@ExtendWith(MockitoExtension.class)
class LoanPaymentServiceTest {

    private static final LocalDate START = LocalDate.of(2024, 3, 16);
    private static final LocalDate DAY = LocalDate.of(2024, 4, 1);
    private static final BigDecimal LOAN_AMOUNT = new BigDecimal("32159.30");

    @Mock
    private LoanPaymentRepository loanPaymentRepository;

    @Mock
    private TransactionRepository transactionRepository;

    @Mock
    private AccountRepository accountRepository;

    @Mock
    private CategoryRepository categoryRepository;

    @Mock
    private AuthFacade authFacade;

    @InjectMocks
    private LoanPaymentService service;

    private final UUID userId = UUID.randomUUID();
    // Checking sorts before the loan, so it is locked first.
    private final UUID checking = new UUID(0, 1);
    private final UUID loanId = new UUID(0, 2);
    private final UUID paymentId = UUID.randomUUID();
    private final UUID category = UUID.randomUUID();
    private final List<LoanPayment> stored = new ArrayList<>();

    @BeforeEach
    void setUp() {
        // Lenient: the history tests don't go through the service.
        lenient().when(authFacade.currentUser()).thenReturn(new CurrentUser(userId, "user@example.com"));
    }

    // --- history ---

    @Test
    void historyComputesRemainingAndPaidPercentNewestFirst() {
        // The first rows of the car loan spreadsheet.
        List<LoanPaymentResponse> rows = LoanPaymentService.history(List.of(
                payment(DAY, "545.86", "95.15"),
                payment(LocalDate.of(2024, 4, 8), "208.59", "0.00"),
                payment(LocalDate.of(2024, 4, 10), "1500.00", "0.00"),
                payment(LocalDate.of(2024, 4, 16), "3000.00", "0.00")), LOAN_AMOUNT);

        assertThat(rows).extracting(LoanPaymentResponse::remaining).usingElementComparator(BigDecimal::compareTo)
                .containsExactly(new BigDecimal("27000.00"), new BigDecimal("30000.00"),
                        new BigDecimal("31500.00"), new BigDecimal("31708.59"));
        assertThat(rows).extracting(LoanPaymentResponse::paidPercent)
                .containsExactly(new BigDecimal("16.04"), new BigDecimal("6.71"), new BigDecimal("2.05"),
                        new BigDecimal("1.40"));
        assertThat(rows.getLast().principal()).isEqualByComparingTo("450.71");
        assertThat(rows.getLast().incomplete()).isFalse();
    }

    @Test
    void historyMarksPaymentWhosePayingAccountWasDeletedAsIncomplete() {
        LoanPayment p = payment(DAY, "100.00", "0.00").toBuilder().transferId(UUID.randomUUID()).build();
        LoanPayment withFrom = p.toBuilder().fromAccountId(checking).build();

        assertThat(LoanPaymentService.history(List.of(p), LOAN_AMOUNT).getFirst().incomplete()).isTrue();
        assertThat(LoanPaymentService.history(List.of(withFrom), LOAN_AMOUNT).getFirst().incomplete()).isFalse();
    }

    @Test
    void listReturnsHistoryOfALoan() {
        given(accountRepository.findByIdAndUserId(loanId, userId)).willReturn(Optional.of(loan()));
        given(loanPaymentRepository.findByUserIdAndAccountId(userId, loanId))
                .willReturn(List.of(payment(DAY, "545.86", "95.15")));

        assertThat(service.list(loanId)).singleElement()
                .satisfies(r -> assertThat(r.remaining()).isEqualByComparingTo("31708.59"));
    }

    @Test
    void listRejectsMissingAccountAndNonLoan() {
        given(accountRepository.findByIdAndUserId(loanId, userId)).willReturn(Optional.empty());
        given(accountRepository.findByIdAndUserId(checking, userId)).willReturn(Optional.of(checking()));

        assertThatThrownBy(() -> service.list(loanId)).isInstanceOf(NotFoundException.class)
                .hasMessage("Account not found");
        assertThatThrownBy(() -> service.list(checking)).isInstanceOf(IllegalArgumentException.class)
                .hasMessage("Account is not a loan");
    }

    // --- create ---

    @Test
    void createFromAccountSavesTransferAndInterestAndLowersDebtByPrincipal() {
        givenLocked(checking(), loan());
        givenStore();
        given(loanPaymentRepository.sumPrincipal(userId, loanId, null)).willReturn(BigDecimal.ZERO);
        given(categoryRepository.existsByIdAndUserId(category, userId)).willReturn(true);

        LoanPaymentResponse response = service.create(loanId,
                new LoanPaymentRequest(DAY, DAY, TransactionStatus.POSTED, new BigDecimal("545.86"),
                        new BigDecimal("95.15"), checking, category));

        InOrder locks = inOrder(accountRepository);
        locks.verify(accountRepository).findByIdAndUserIdForUpdate(checking, userId);
        locks.verify(accountRepository).findByIdAndUserIdForUpdate(loanId, userId);
        List<Transaction> parts = savedParts(3);
        Transaction out = parts.get(0);
        Transaction in = parts.get(1);
        Transaction interest = parts.get(2);
        assertThat(out.getAccountId()).isEqualTo(checking);
        assertThat(out.getAmount()).isEqualByComparingTo("-545.86");
        assertThat(in.getAccountId()).isEqualTo(loanId);
        assertThat(in.getAmount()).isEqualByComparingTo("545.86");
        assertThat(out.getTransferId()).isNotNull().isEqualTo(in.getTransferId());
        assertThat(interest.getAccountId()).isEqualTo(loanId);
        assertThat(interest.getAmount()).isEqualByComparingTo("-95.15");
        assertThat(interest.getTransferId()).isNull();
        assertThat(interest.getCategoryId()).isEqualTo(category);
        assertThat(out.getCategoryId()).isNull();
        assertThat(parts).allSatisfy(t -> {
            assertThat(t.getLoanPaymentId()).isEqualTo(response.id());
            assertThat(t.getStatus()).isEqualTo(TransactionStatus.POSTED);
            assertThat(t.getTransactionDate()).isEqualTo(DAY);
            assertThat(t.getPostDate()).isEqualTo(DAY);
            assertThat(t.getCurrency()).isEqualTo("USD");
            assertThat(t.getUserId()).isEqualTo(userId);
        });
        assertThat(out.getDescription()).isEqualTo("Loan payment");
        assertThat(interest.getDescription()).isEqualTo("Loan interest");
        verify(accountRepository).adjustBalance(checking, userId, new BigDecimal("-545.86"));
        verify(accountRepository).adjustBalance(loanId, userId, new BigDecimal("450.71"));
        assertThat(response.principal()).isEqualByComparingTo("450.71");
        assertThat(response.remaining()).isEqualByComparingTo("31708.59");
        assertThat(response.paidPercent()).isEqualByComparingTo("1.40");
        assertThat(response.createdAt().getNano() % 1000).isZero();
    }

    @Test
    void createWithoutFromAccountAndInterestSavesOneTransactionOnTheLoan() {
        givenLocked(loan());
        givenStore();
        given(loanPaymentRepository.sumPrincipal(userId, loanId, null)).willReturn(BigDecimal.ZERO);

        service.create(loanId, request("208.59", "0.00", null, TransactionStatus.POSTED));

        Transaction only = savedParts(1).getFirst();
        assertThat(only.getAccountId()).isEqualTo(loanId);
        assertThat(only.getAmount()).isEqualByComparingTo("208.59");
        assertThat(only.getTransferId()).isNull();
        verify(accountRepository).adjustBalance(loanId, userId, new BigDecimal("208.59"));
    }

    @Test
    void createPendingDropsPostDateAndKeepsBalances() {
        givenLocked(checking(), loan());
        givenStore();
        given(loanPaymentRepository.sumPrincipal(userId, loanId, null)).willReturn(BigDecimal.ZERO);

        LoanPaymentResponse response = service.create(loanId,
                request("545.86", "95.15", checking, TransactionStatus.PENDING));

        assertThat(response.postDate()).isNull();
        assertThat(response.status()).isEqualTo(TransactionStatus.PENDING);
        assertThat(savedParts(3)).allSatisfy(t -> assertThat(t.getPostDate()).isNull());
        verify(accountRepository, never()).adjustBalance(any(), any(), any());
    }

    @Test
    void createRejectsMissingAccountNonLoanAndArchivedLoan() {
        givenLocked(checking());
        given(accountRepository.findByIdAndUserIdForUpdate(loanId, userId)).willReturn(Optional.empty());
        assertCreateRejected(loanId, request("1.00", "0.00", null, TransactionStatus.POSTED),
                NotFoundException.class, "Account not found");
        assertCreateRejected(checking, request("1.00", "0.00", null, TransactionStatus.POSTED),
                IllegalArgumentException.class, "Account is not a loan");

        givenLocked(loan().toBuilder().archived(true).build());
        assertCreateRejected(loanId, request("1.00", "0.00", null, TransactionStatus.POSTED),
                IllegalArgumentException.class, "Cannot add a payment to an archived loan");
    }

    @Test
    void createRejectsInvalidAmountsAndDates() {
        givenLocked(loan());
        assertCreateRejected(loanId, request("10.00", "10.01", null, TransactionStatus.POSTED),
                IllegalArgumentException.class, "Interest cannot be more than the total");
        assertCreateRejected(loanId, new LoanPaymentRequest(DAY, null, TransactionStatus.POSTED,
                        BigDecimal.TEN, BigDecimal.ZERO, null, null),
                IllegalArgumentException.class, "Posted date is required when status is POSTED");
        assertCreateRejected(loanId, new LoanPaymentRequest(DAY, DAY.minusDays(1), TransactionStatus.POSTED,
                        BigDecimal.TEN, BigDecimal.ZERO, null, null),
                IllegalArgumentException.class, "Posted date cannot be before the payment date");
        assertCreateRejected(loanId, new LoanPaymentRequest(START.minusDays(1), null, TransactionStatus.PENDING,
                        BigDecimal.TEN, BigDecimal.ZERO, null, null),
                IllegalArgumentException.class, "Payment date cannot be before the loan start date 2024-03-16");
    }

    @Test
    void createAcceptsInterestEqualToTotalAndPaymentOnTheStartDate() {
        givenLocked(loan());
        givenStore();
        given(loanPaymentRepository.sumPrincipal(userId, loanId, null)).willReturn(BigDecimal.ZERO);

        service.create(loanId, new LoanPaymentRequest(START, START, TransactionStatus.POSTED,
                new BigDecimal("10.00"), new BigDecimal("10.00"), null, null));

        // +10 in, -10 interest: the debt doesn't change.
        assertThat(savedParts(2)).extracting(Transaction::getAmount).usingElementComparator(BigDecimal::compareTo)
                .containsExactly(new BigDecimal("10.00"), new BigDecimal("-10.00"));
        verify(accountRepository, never()).adjustBalance(any(), any(), any());
    }

    @Test
    void createRejectsInvalidPayingAccount() {
        UUID missing = new UUID(0, 3);
        UUID archived = new UUID(0, 4);
        UUID euro = new UUID(0, 5);
        UUID otherLoan = new UUID(0, 6);
        givenLocked(loan(), checking().toBuilder().id(archived).archived(true).build(),
                checking().toBuilder().id(euro).currency("EUR").build(), loan().toBuilder().id(otherLoan).build());
        given(accountRepository.findByIdAndUserIdForUpdate(missing, userId)).willReturn(Optional.empty());

        assertCreateRejected(loanId, request("1.00", "0.00", loanId, TransactionStatus.POSTED),
                IllegalArgumentException.class, "Cannot pay a loan from itself");
        assertCreateRejected(loanId, request("1.00", "0.00", otherLoan, TransactionStatus.POSTED),
                IllegalArgumentException.class, "Cannot pay a loan from another loan");
        assertCreateRejected(loanId, request("1.00", "0.00", missing, TransactionStatus.POSTED),
                NotFoundException.class, "Source account not found");
        assertCreateRejected(loanId, request("1.00", "0.00", archived, TransactionStatus.POSTED),
                IllegalArgumentException.class, "Cannot pay from an archived account");
        assertCreateRejected(loanId, request("1.00", "0.00", euro, TransactionStatus.POSTED),
                IllegalArgumentException.class, "Payments between different currencies are not supported (EUR to USD)");
    }

    @Test
    void createRejectsAnotherUsersCategory() {
        givenLocked(loan());
        given(categoryRepository.existsByIdAndUserId(category, userId)).willReturn(false);

        assertCreateRejected(loanId, new LoanPaymentRequest(DAY, DAY, TransactionStatus.POSTED, BigDecimal.TEN,
                BigDecimal.ONE, null, category), NotFoundException.class, "Category not found");
    }

    @Test
    void createRejectsPrincipalAboveTheRemainingAmount() {
        givenLocked(loan());
        given(loanPaymentRepository.sumPrincipal(userId, loanId, null)).willReturn(new BigDecimal("32000.00"));

        assertCreateRejected(loanId, request("200.00", "40.69", null, TransactionStatus.POSTED),
                IllegalArgumentException.class, "Principal 159.31 is more than the remaining loan amount 159.30");
    }

    @Test
    void createAcceptsThePrincipalThatPaysOffTheLoan() {
        givenLocked(loan());
        givenStore();
        given(loanPaymentRepository.sumPrincipal(userId, loanId, null)).willReturn(new BigDecimal("32000.00"));

        LoanPaymentResponse response = service.create(loanId,
                request("200.00", "40.70", null, TransactionStatus.POSTED));

        assertThat(response.remaining()).isEqualByComparingTo("32000.00"); // only this payment is in the stub
        verify(loanPaymentRepository).save(any());
    }

    // --- update ---

    @Test
    void updateReplacesThePartsAndNetsTheBalances() {
        LoanPayment existing = payment(DAY, "500.00", "50.00").toBuilder().id(paymentId).build();
        given(loanPaymentRepository.findByIdAndUserIdForUpdate(paymentId, userId)).willReturn(Optional.of(existing));
        UUID transferId = UUID.randomUUID();
        List<Transaction> oldParts = List.of(
                part(checking, "-500.00", transferId), part(loanId, "500.00", transferId), part(loanId, "-50.00", null));
        given(transactionRepository.findByLoanPaymentIdAndUserId(paymentId, userId)).willReturn(oldParts);
        given(transactionRepository.findByLoanPaymentIdAndUserIdForUpdate(paymentId, userId)).willReturn(oldParts);
        givenLocked(checking(), loan());
        given(loanPaymentRepository.sumPrincipal(userId, loanId, paymentId)).willReturn(BigDecimal.ZERO);
        given(loanPaymentRepository.update(any())).willReturn(1);
        given(loanPaymentRepository.findByUserIdAndAccountId(userId, loanId)).willAnswer(inv -> List.of(
                payment(DAY, "600.00", "60.00").toBuilder().id(paymentId).build()));

        LoanPaymentResponse response = service.update(loanId, paymentId,
                request("600.00", "60.00", null, TransactionStatus.POSTED));

        verify(transactionRepository).deleteByLoanPaymentIdAndUserId(paymentId, userId);
        ArgumentCaptor<LoanPayment> updated = ArgumentCaptor.forClass(LoanPayment.class);
        verify(loanPaymentRepository).update(updated.capture());
        assertThat(updated.getValue().getId()).isEqualTo(paymentId);
        assertThat(updated.getValue().getCreatedAt()).isEqualTo(existing.getCreatedAt());
        assertThat(updated.getValue().getTotal()).isEqualByComparingTo("600.00");
        assertThat(savedParts(2)).allSatisfy(t -> assertThat(t.getLoanPaymentId()).isEqualTo(paymentId));
        // Old: checking -500, loan +450. New: loan +540.
        verify(accountRepository).adjustBalance(checking, userId, new BigDecimal("500.00"));
        verify(accountRepository).adjustBalance(loanId, userId, new BigDecimal("90.00"));
        assertThat(response.principal()).isEqualByComparingTo("540.00");
    }

    @Test
    void updateMayKeepAnArchivedPayingAccount() {
        LoanPayment existing = payment(DAY, "500.00", "0.00").toBuilder().id(paymentId).build();
        given(loanPaymentRepository.findByIdAndUserIdForUpdate(paymentId, userId)).willReturn(Optional.of(existing));
        UUID transferId = UUID.randomUUID();
        List<Transaction> oldParts = List.of(part(checking, "-500.00", transferId), part(loanId, "500.00", transferId));
        given(transactionRepository.findByLoanPaymentIdAndUserId(paymentId, userId)).willReturn(oldParts);
        given(transactionRepository.findByLoanPaymentIdAndUserIdForUpdate(paymentId, userId)).willReturn(oldParts);
        givenLocked(checking().toBuilder().archived(true).build(), loan());
        given(loanPaymentRepository.sumPrincipal(userId, loanId, paymentId)).willReturn(BigDecimal.ZERO);
        given(loanPaymentRepository.update(any())).willReturn(1);
        given(loanPaymentRepository.findByUserIdAndAccountId(userId, loanId)).willReturn(List.of(existing));

        service.update(loanId, paymentId, request("500.00", "0.00", checking, TransactionStatus.POSTED));

        // Same effect as before: nothing to adjust.
        verify(accountRepository, never()).adjustBalance(any(), any(), any());
        verify(transactionRepository, times(2)).save(any());
    }

    @Test
    void updateRejectsMissingOrOtherLoansPayment() {
        given(loanPaymentRepository.findByIdAndUserIdForUpdate(paymentId, userId))
                .willReturn(Optional.empty())
                .willReturn(Optional.of(payment(DAY, "1.00", "0.00").toBuilder().accountId(checking).build()));

        for (int i = 0; i < 2; i++) {
            assertThatThrownBy(() -> service.update(loanId, paymentId,
                    request("1.00", "0.00", null, TransactionStatus.POSTED)))
                    .isInstanceOf(NotFoundException.class)
                    .hasMessage("Loan payment not found");
        }
        verify(transactionRepository, never()).deleteByLoanPaymentIdAndUserId(any(), any());
    }

    @Test
    void updateLocksTheAccountsBeforeThePayment() {
        LoanPayment existing = payment(DAY, "500.00", "0.00");
        given(loanPaymentRepository.findByIdAndUserIdForUpdate(paymentId, userId)).willReturn(Optional.of(existing));
        givenLocked(checking(), loan());
        given(loanPaymentRepository.sumPrincipal(userId, loanId, paymentId)).willReturn(BigDecimal.ZERO);
        given(loanPaymentRepository.update(any())).willReturn(1);
        given(loanPaymentRepository.findByUserIdAndAccountId(userId, loanId)).willReturn(List.of(existing));

        service.update(loanId, paymentId, request("500.00", "0.00", checking, TransactionStatus.POSTED));

        InOrder locks = inOrder(transactionRepository, accountRepository, loanPaymentRepository);
        locks.verify(transactionRepository).findByLoanPaymentIdAndUserId(paymentId, userId);
        locks.verify(accountRepository).findByIdAndUserIdForUpdate(checking, userId);
        locks.verify(accountRepository).findByIdAndUserIdForUpdate(loanId, userId);
        locks.verify(loanPaymentRepository).findByIdAndUserIdForUpdate(paymentId, userId);
        locks.verify(transactionRepository).findByLoanPaymentIdAndUserIdForUpdate(paymentId, userId);
    }

    @Test
    void updateAndDeleteRejectAPayingAccountChangedBeforeTheLocks() {
        UUID other = new UUID(0, 7);
        UUID transferId = UUID.randomUUID();
        given(transactionRepository.findByLoanPaymentIdAndUserId(paymentId, userId))
                .willReturn(List.of(part(checking, "-500.00", transferId), part(loanId, "500.00", transferId)));
        // A concurrent edit moved the payment to another account before ours got the locks.
        given(transactionRepository.findByLoanPaymentIdAndUserIdForUpdate(paymentId, userId))
                .willReturn(List.of(part(other, "-500.00", transferId), part(loanId, "500.00", transferId)));
        given(loanPaymentRepository.findByIdAndUserIdForUpdate(paymentId, userId))
                .willReturn(Optional.of(payment(DAY, "500.00", "0.00")));

        assertThatThrownBy(() -> service.update(loanId, paymentId,
                request("500.00", "0.00", null, TransactionStatus.POSTED)))
                .isInstanceOf(ConflictException.class)
                .hasMessage("This loan payment was changed at the same time; please try again");
        assertThatThrownBy(() -> service.delete(loanId, paymentId))
                .isInstanceOf(ConflictException.class);
        verify(transactionRepository, never()).deleteByLoanPaymentIdAndUserId(any(), any());
        verify(accountRepository, never()).adjustBalance(any(), any(), any());
    }

    @Test
    void updateRejectsPaymentWhosePayingAccountWasDeleted() {
        given(loanPaymentRepository.findByIdAndUserIdForUpdate(paymentId, userId))
                .willReturn(Optional.of(payment(DAY, "500.00", "0.00")));
        given(transactionRepository.findByLoanPaymentIdAndUserIdForUpdate(paymentId, userId))
                .willReturn(List.of(part(loanId, "500.00", UUID.randomUUID())));

        assertThatThrownBy(() -> service.update(loanId, paymentId,
                request("500.00", "0.00", null, TransactionStatus.POSTED)))
                .isInstanceOf(ConflictException.class)
                .hasMessageContaining("delete it instead");
        verify(transactionRepository, never()).deleteByLoanPaymentIdAndUserId(any(), any());
    }

    @Test
    void updateThrowsWhenThePaymentRowIsGone() {
        given(loanPaymentRepository.findByIdAndUserIdForUpdate(paymentId, userId))
                .willReturn(Optional.of(payment(DAY, "500.00", "0.00")));
        given(transactionRepository.findByLoanPaymentIdAndUserIdForUpdate(paymentId, userId)).willReturn(List.of());
        givenLocked(loan());
        given(loanPaymentRepository.sumPrincipal(userId, loanId, paymentId)).willReturn(BigDecimal.ZERO);
        given(loanPaymentRepository.update(any())).willReturn(0);

        assertThatThrownBy(() -> service.update(loanId, paymentId,
                request("500.00", "0.00", null, TransactionStatus.POSTED)))
                .isInstanceOf(NotFoundException.class);
        verify(accountRepository, never()).adjustBalance(any(), any(), any());
    }

    // --- delete ---

    @Test
    void deleteRemovesPartsAndPaymentAndReversesBalances() {
        given(loanPaymentRepository.findByIdAndUserIdForUpdate(paymentId, userId))
                .willReturn(Optional.of(payment(DAY, "545.86", "95.15")));
        UUID transferId = UUID.randomUUID();
        List<Transaction> parts = List.of(part(checking, "-545.86", transferId), part(loanId, "545.86", transferId),
                part(loanId, "-95.15", null));
        given(transactionRepository.findByLoanPaymentIdAndUserId(paymentId, userId)).willReturn(parts);
        given(transactionRepository.findByLoanPaymentIdAndUserIdForUpdate(paymentId, userId)).willReturn(parts);

        service.delete(loanId, paymentId);

        // Accounts first (in id order), then the payment and its transactions: the order of an account delete.
        InOrder locks = inOrder(accountRepository, loanPaymentRepository, transactionRepository);
        locks.verify(accountRepository).findByIdAndUserIdForUpdate(checking, userId);
        locks.verify(accountRepository).findByIdAndUserIdForUpdate(loanId, userId);
        locks.verify(loanPaymentRepository).findByIdAndUserIdForUpdate(paymentId, userId);
        locks.verify(transactionRepository).findByLoanPaymentIdAndUserIdForUpdate(paymentId, userId);
        InOrder order = inOrder(transactionRepository, loanPaymentRepository);
        order.verify(transactionRepository).deleteByLoanPaymentIdAndUserId(paymentId, userId);
        order.verify(loanPaymentRepository).deleteByIdAndUserId(paymentId, userId);
        verify(accountRepository).adjustBalance(checking, userId, new BigDecimal("545.86"));
        verify(accountRepository).adjustBalance(loanId, userId, new BigDecimal("-450.71"));
    }

    @Test
    void deleteOfMissingOrOtherLoansPaymentIsNoOp() {
        given(loanPaymentRepository.findByIdAndUserIdForUpdate(paymentId, userId))
                .willReturn(Optional.empty())
                .willReturn(Optional.of(payment(DAY, "1.00", "0.00").toBuilder().accountId(checking).build()));

        service.delete(loanId, paymentId);
        service.delete(loanId, paymentId);

        verify(transactionRepository, never()).deleteByLoanPaymentIdAndUserId(any(), any());
        verify(loanPaymentRepository, never()).deleteByIdAndUserId(any(), any());
    }

    // --- helpers ---

    private <E extends RuntimeException> void assertCreateRejected(UUID accountId, LoanPaymentRequest request,
                                                                   Class<E> type, String message) {
        assertThatThrownBy(() -> service.create(accountId, request)).isInstanceOf(type).hasMessage(message);
        verify(loanPaymentRepository, never()).save(any());
        verify(transactionRepository, never()).save(any());
    }

    private Account loan() {
        return Account.builder()
                .id(loanId)
                .userId(userId)
                .name("Car")
                .type(AccountType.LOAN)
                .currency("USD")
                .currentBalance(LOAN_AMOUNT.negate())
                .loanAmount(LOAN_AMOUNT)
                .loanStartDate(START)
                .createdAt(Instant.now())
                .build();
    }

    private Account checking() {
        return Account.builder()
                .id(checking)
                .userId(userId)
                .name("Checking")
                .type(AccountType.CHECKING)
                .currency("usd")
                .currentBalance(BigDecimal.ZERO)
                .createdAt(Instant.now())
                .build();
    }

    private void givenLocked(Account... accounts) {
        for (Account a : accounts) {
            given(accountRepository.findByIdAndUserIdForUpdate(a.getId(), userId)).willReturn(Optional.of(a));
        }
    }

    /** Saved payments are returned by the history query, as by the database. */
    private void givenStore() {
        willAnswer(inv -> stored.add(inv.getArgument(0))).given(loanPaymentRepository).save(any());
        given(loanPaymentRepository.findByUserIdAndAccountId(userId, loanId)).willAnswer(inv -> stored);
    }

    private List<Transaction> savedParts(int count) {
        ArgumentCaptor<Transaction> saved = ArgumentCaptor.forClass(Transaction.class);
        verify(transactionRepository, times(count)).save(saved.capture());
        return saved.getAllValues();
    }

    private LoanPayment payment(LocalDate date, String total, String interest) {
        return LoanPayment.builder()
                .id(paymentId)
                .userId(userId)
                .accountId(loanId)
                .paymentDate(date)
                .postDate(date)
                .status(TransactionStatus.POSTED)
                .total(new BigDecimal(total))
                .interest(new BigDecimal(interest))
                .createdAt(Instant.parse("2024-04-01T10:00:00Z"))
                .build();
    }

    private Transaction part(UUID accountId, String amount, UUID transferId) {
        return Transaction.builder()
                .id(UUID.randomUUID())
                .userId(userId)
                .accountId(accountId)
                .amount(new BigDecimal(amount))
                .status(TransactionStatus.POSTED)
                .transferId(transferId)
                .loanPaymentId(paymentId)
                .build();
    }

    private static LoanPaymentRequest request(String total, String interest, UUID from, TransactionStatus status) {
        return new LoanPaymentRequest(DAY, DAY, status, new BigDecimal(total), new BigDecimal(interest), from, null);
    }
}
