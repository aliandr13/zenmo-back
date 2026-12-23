package com.github.aliandr13.zenmo.service;

import com.github.aliandr13.zenmo.account.Account;
import com.github.aliandr13.zenmo.account.AccountType;
import com.github.aliandr13.zenmo.bill.Bill;
import com.github.aliandr13.zenmo.bill.BillRepository;
import com.github.aliandr13.zenmo.common.ConflictException;
import com.github.aliandr13.zenmo.common.NotFoundException;
import com.github.aliandr13.zenmo.repository.AccountRepository;
import com.github.aliandr13.zenmo.repository.CategoryRepository;
import com.github.aliandr13.zenmo.security.AuthFacade;
import com.github.aliandr13.zenmo.security.CurrentUser;
import com.github.aliandr13.zenmo.transaction.Transaction;
import com.github.aliandr13.zenmo.transaction.TransactionRepository;
import com.github.aliandr13.zenmo.transaction.TransactionService;
import com.github.aliandr13.zenmo.transaction.TransactionStatus;
import com.github.aliandr13.zenmo.transaction.dto.TransactionRequest;
import com.github.aliandr13.zenmo.transaction.dto.TransactionResponse;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

@ExtendWith(MockitoExtension.class)
class TransactionServiceTest {

    @Mock
    private TransactionRepository transactionRepository;

    @Mock
    private AccountRepository accountRepository;

    @Mock
    private CategoryRepository categoryRepository;

    @Mock
    private BillRepository billRepository;

    @Mock
    private AuthFacade authFacade;

    @InjectMocks
    private TransactionService transactionService;

    @Test
    void listFiltersByAccountIdWhenPresent() {
        UUID userId = UUID.randomUUID();
        UUID accountId = UUID.randomUUID();
        Pageable pageable = PageRequest.of(0, 10);
        given(authFacade.currentUser()).willReturn(new CurrentUser(userId, "user@example.com"));

        Transaction txn = new Transaction(
                UUID.randomUUID(),
                userId,
                accountId,
                null,
                LocalDate.now(),
                LocalDate.now(),
                BigDecimal.valueOf(10000L),
                "USD",
                "desc",
                "merchant",
                TransactionStatus.PENDING,
                Instant.now(),
                null,
                null,
                null, null
        );
        given(transactionRepository.findByUserIdAndAccountIdOrderByTransactionDateDescCreatedAtDesc(
                userId, accountId, pageable))
                .willReturn(new PageImpl<>(List.of(txn)));

        Page<TransactionResponse> page =
                transactionService.list(Optional.of(accountId), Optional.empty(), Optional.empty(), pageable);

        assertThat(page.getTotalElements()).isEqualTo(1);
        assertThat(page.getContent().getFirst().accountId()).isEqualTo(accountId);
    }

    @Test
    void listReturnsAllUserTransactionsWhenNoFilters() {
        UUID userId = UUID.randomUUID();
        Pageable pageable = PageRequest.of(0, 10);
        givenUser(userId);
        given(transactionRepository.findByUserIdOrderByTransactionDateDescCreatedAtDesc(userId, pageable))
                .willReturn(new PageImpl<>(List.of()));

        Page<TransactionResponse> page =
                transactionService.list(Optional.empty(), Optional.empty(), Optional.empty(), pageable);

        assertThat(page.getTotalElements()).isZero();
        verifyNoInteractions(accountRepository);
    }

    @Test
    void listFiltersByDateRangeWhenBothDatesPresent() {
        UUID userId = UUID.randomUUID();
        Pageable pageable = PageRequest.of(0, 10);
        LocalDate from = LocalDate.of(2026, 11, 1);
        LocalDate to = LocalDate.of(2026, 11, 30);
        givenUser(userId);
        given(transactionRepository.findByUserIdAndTransactionDateBetweenOrderByTransactionDateDescCreatedAtDesc(
                userId, from, to, pageable))
                .willReturn(new PageImpl<>(List.of()));

        transactionService.list(Optional.empty(), Optional.of(from), Optional.of(to), pageable);

        verify(transactionRepository).findByUserIdAndTransactionDateBetweenOrderByTransactionDateDescCreatedAtDesc(
                userId, from, to, pageable);
        verify(transactionRepository, never()).findByUserIdOrderByTransactionDateDescCreatedAtDesc(any(), any());
    }

    @Test
    void listIgnoresDateFilterWhenOnlyOneDatePresent() {
        UUID userId = UUID.randomUUID();
        Pageable pageable = PageRequest.of(0, 10);
        givenUser(userId);
        given(transactionRepository.findByUserIdOrderByTransactionDateDescCreatedAtDesc(userId, pageable))
                .willReturn(new PageImpl<>(List.of()));

        transactionService.list(Optional.empty(), Optional.of(LocalDate.of(2026, 11, 1)), Optional.empty(), pageable);
        transactionService.list(Optional.empty(), Optional.empty(), Optional.of(LocalDate.of(2026, 11, 30)), pageable);

        verify(transactionRepository, never())
                .findByUserIdAndTransactionDateBetweenOrderByTransactionDateDescCreatedAtDesc(any(), any(), any(), any());
    }

    @Test
    void listByAccountQueriesScopedToUserWithoutAccountLookup() {
        UUID userId = UUID.randomUUID();
        UUID accountId = UUID.randomUUID();
        Pageable pageable = PageRequest.of(0, 10);
        givenUser(userId);
        given(transactionRepository.findByUserIdAndAccountIdOrderByTransactionDateDescCreatedAtDesc(
                userId, accountId, pageable))
                .willReturn(new PageImpl<>(List.of()));

        Page<TransactionResponse> page =
                transactionService.list(Optional.of(accountId), Optional.empty(), Optional.empty(), pageable);

        assertThat(page.getTotalElements()).isZero();
        verifyNoInteractions(accountRepository);
    }

    @Test
    void getReturnsTransactionForCurrentUser() {
        UUID userId = UUID.randomUUID();
        UUID txnId = UUID.randomUUID();
        UUID accountId = UUID.randomUUID();
        given(authFacade.currentUser()).willReturn(new CurrentUser(userId, "user@example.com"));

        Transaction txn = new Transaction(
                txnId,
                userId,
                accountId,
                null,
                LocalDate.now(),
                LocalDate.now(),
                BigDecimal.valueOf(10000L),
                "USD",
                "desc",
                "merchant",
                TransactionStatus.PENDING,
                Instant.now(),
                null,
                null,
                null, null
        );
        given(transactionRepository.findByIdAndUserId(txnId, userId)).willReturn(Optional.of(txn));

        TransactionResponse response = transactionService.get(txnId);

        assertThat(response.id()).isEqualTo(txnId);
        assertThat(response.accountId()).isEqualTo(accountId);
    }

    @Test
    void getThrowsWhenTransactionNotFound() {
        UUID userId = UUID.randomUUID();
        UUID txnId = UUID.randomUUID();
        given(authFacade.currentUser()).willReturn(new CurrentUser(userId, "user@example.com"));
        given(transactionRepository.findByIdAndUserId(txnId, userId)).willReturn(Optional.empty());

        assertThatThrownBy(() -> transactionService.get(txnId))
                .isInstanceOf(NotFoundException.class)
                .hasMessageContaining("Transaction not found");
    }

    @Test
    void createPendingPersistsTransactionWithoutChangingBalance() {
        UUID userId = UUID.randomUUID();
        UUID accountId = UUID.randomUUID();
        givenUser(userId);
        givenAccount(accountId, userId, AccountType.CHECKING, "USD");

        TransactionResponse response = transactionService.create(
                request(accountId, "10000", "USD", TransactionStatus.PENDING));

        assertThat(response.accountId()).isEqualTo(accountId);
        assertThat(response.amount()).isEqualByComparingTo("10000");
        verify(transactionRepository).save(any(Transaction.class));
        verify(accountRepository, never()).adjustBalance(any(), any(), any());
    }

    @ParameterizedTest
    @CsvSource({
        "CHECKING, -50.00",
        "CHECKING, 100.00",
        "CASH, -12.34",
        "SAVINGS, 250.00",
        "CREDIT, -50.00",
        "CREDIT, 75.00"
    })
    void createPostedAdjustsBalanceBySignedAmount(AccountType type, BigDecimal amount) {
        UUID userId = UUID.randomUUID();
        UUID accountId = UUID.randomUUID();
        givenUser(userId);
        givenAccount(accountId, userId, type, "USD");

        transactionService.create(request(accountId, amount.toPlainString(), "USD", TransactionStatus.POSTED));

        InOrder inOrder = inOrder(transactionRepository, accountRepository);
        inOrder.verify(accountRepository).findByIdAndUserIdForUpdate(accountId, userId);
        inOrder.verify(transactionRepository).save(any(Transaction.class));
        inOrder.verify(accountRepository).adjustBalance(accountId, userId, amount);
        verify(accountRepository, never()).findByIdAndUserId(any(), any());
    }

    @Test
    void createValidatesTheLockedAccount() {
        UUID userId = UUID.randomUUID();
        UUID accountId = UUID.randomUUID();
        givenUser(userId);
        // The currency changed after an unlocked read would have seen USD.
        lenient().when(accountRepository.findByIdAndUserId(accountId, userId)).thenReturn(Optional.of(
                Account.builder().id(accountId).userId(userId).name("Acc").type(AccountType.CHECKING)
                        .currency("USD").currentBalance(BigDecimal.ZERO).createdAt(Instant.now()).build()));
        given(accountRepository.findByIdAndUserIdForUpdate(accountId, userId)).willReturn(Optional.of(
                Account.builder().id(accountId).userId(userId).name("Acc").type(AccountType.CHECKING)
                        .currency("EUR").currentBalance(BigDecimal.ZERO).createdAt(Instant.now()).build()));

        assertThatThrownBy(() -> transactionService.create(
                request(accountId, "-5.00", "USD", TransactionStatus.POSTED)))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("does not match account currency EUR");
        verify(transactionRepository, never()).save(any());
    }

    @ParameterizedTest
    @NullSource
    @ValueSource(strings = {"", "   ", "\t\n"})
    void createStoresBlankDescriptionAsNull(String description) {
        UUID userId = UUID.randomUUID();
        UUID accountId = UUID.randomUUID();
        givenUser(userId);
        givenAccount(accountId, userId, AccountType.CHECKING, "USD");

        TransactionResponse response = transactionService.create(
                request(accountId, "-5.00", "USD", TransactionStatus.PENDING, description));

        assertThat(response.description()).isNull();
    }

    @Test
    void createTrimsDescription() {
        UUID userId = UUID.randomUUID();
        UUID accountId = UUID.randomUUID();
        givenUser(userId);
        givenAccount(accountId, userId, AccountType.CHECKING, "USD");

        TransactionResponse response = transactionService.create(
                request(accountId, "-5.00", "USD", TransactionStatus.PENDING, "  Coffee  "));

        assertThat(response.description()).isEqualTo("Coffee");
    }

    @Test
    void createAcceptsCurrencyInDifferentCase() {
        UUID userId = UUID.randomUUID();
        UUID accountId = UUID.randomUUID();
        givenUser(userId);
        givenAccount(accountId, userId, AccountType.CHECKING, "USD");

        transactionService.create(request(accountId, "-5.00", "usd", TransactionStatus.POSTED));

        verify(accountRepository).adjustBalance(accountId, userId, new BigDecimal("-5.00"));
    }

    @Test
    void createAndUpdateRejectALoanAccount() {
        UUID userId = UUID.randomUUID();
        UUID accountId = UUID.randomUUID();
        UUID txnId = UUID.randomUUID();
        givenUser(userId);
        givenAccount(accountId, userId, AccountType.LOAN, "USD");
        givenTxn(txnId, userId,
                Optional.of(txn(txnId, userId, UUID.randomUUID(), "-5.00", TransactionStatus.POSTED)));

        assertThatThrownBy(() -> transactionService.create(
                request(accountId, "-5.00", "USD", TransactionStatus.POSTED)))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("Money moves on a loan only through its loan payments");
        assertThatThrownBy(() -> transactionService.update(txnId,
                request(accountId, "-5.00", "USD", TransactionStatus.POSTED)))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("Money moves on a loan only through its loan payments");
        verify(transactionRepository, never()).save(any());
        verify(transactionRepository, never()).update(any());
        verify(accountRepository, never()).adjustBalance(any(), any(), any());
    }

    @Test
    void createThrowsWhenCurrencyDoesNotMatchAccount() {
        UUID userId = UUID.randomUUID();
        UUID accountId = UUID.randomUUID();
        givenUser(userId);
        givenAccount(accountId, userId, AccountType.CHECKING, "USD");

        assertThatThrownBy(() -> transactionService.create(
                request(accountId, "-5.00", "EUR", TransactionStatus.POSTED)))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("EUR")
                .hasMessageContaining("USD");
        verify(transactionRepository, never()).save(any());
        verify(accountRepository, never()).adjustBalance(any(), any(), any());
    }

    @Test
    void createThrowsWhenAccountNotFoundForUser() {
        UUID userId = UUID.randomUUID();
        UUID accountId = UUID.randomUUID();
        givenUser(userId);
        given(accountRepository.findByIdAndUserIdForUpdate(accountId, userId)).willReturn(Optional.empty());

        assertThatThrownBy(() -> transactionService.create(
                request(accountId, "10000", "USD", TransactionStatus.POSTED)))
                .isInstanceOf(NotFoundException.class)
                .hasMessageContaining("Account not found");
        verify(transactionRepository, never()).save(any());
        verify(accountRepository, never()).adjustBalance(any(), any(), any());
    }

    @Test
    void createThrowsWhenPostedWithoutPostDate() {
        UUID userId = UUID.randomUUID();
        UUID accountId = UUID.randomUUID();
        givenUser(userId);
        givenAccount(accountId, userId, AccountType.CHECKING, "USD");

        assertThatThrownBy(() -> transactionService.create(
                requestWithPostDate(accountId, "-5.00", "USD", TransactionStatus.POSTED, null)))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("Posted date is required");
        verify(transactionRepository, never()).save(any());
        verify(accountRepository, never()).adjustBalance(any(), any(), any());
    }

    @Test
    void createThrowsWhenPostDateBeforeTransactionDate() {
        UUID userId = UUID.randomUUID();
        UUID accountId = UUID.randomUUID();
        givenUser(userId);
        givenAccount(accountId, userId, AccountType.CHECKING, "USD");

        assertThatThrownBy(() -> transactionService.create(
                requestWithPostDate(accountId, "-5.00", "USD", TransactionStatus.POSTED, LocalDate.of(2026, 10, 31))))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("Posted date cannot be before the transaction date");
        verify(transactionRepository, never()).save(any());
        verify(accountRepository, never()).adjustBalance(any(), any(), any());
    }

    @Test
    void createAcceptsPostDateOnTransactionDate() {
        UUID userId = UUID.randomUUID();
        UUID accountId = UUID.randomUUID();
        givenUser(userId);
        givenAccount(accountId, userId, AccountType.CHECKING, "USD");

        TransactionResponse response = transactionService.create(
                requestWithPostDate(accountId, "-5.00", "USD", TransactionStatus.POSTED, LocalDate.of(2026, 11, 1)));

        assertThat(response.postDate()).isEqualTo(LocalDate.of(2026, 11, 1));
    }

    @Test
    void createPendingIgnoresPostDateBeforeTransactionDate() {
        UUID userId = UUID.randomUUID();
        UUID accountId = UUID.randomUUID();
        givenUser(userId);
        givenAccount(accountId, userId, AccountType.CHECKING, "USD");

        TransactionResponse response = transactionService.create(
                requestWithPostDate(accountId, "-5.00", "USD", TransactionStatus.PENDING, LocalDate.of(2026, 10, 31)));

        assertThat(response.postDate()).isNull();
    }

    @Test
    void updateThrowsWhenPostDateBeforeTransactionDate() {
        UUID userId = UUID.randomUUID();
        UUID accountId = UUID.randomUUID();
        UUID txnId = UUID.randomUUID();
        givenUser(userId);
        givenTxn(txnId, userId, Optional.of(
                txn(txnId, userId, accountId, "-50.00", TransactionStatus.PENDING)));
        givenAccount(accountId, userId, AccountType.CHECKING, "USD");

        assertThatThrownBy(() -> transactionService.update(txnId,
                requestWithPostDate(accountId, "-50.00", "USD", TransactionStatus.POSTED, LocalDate.of(2026, 10, 31))))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("Posted date cannot be before the transaction date");
        verify(transactionRepository, never()).update(any());
        verify(accountRepository, never()).adjustBalance(any(), any(), any());
    }

    @Test
    void createPendingDropsPostDate() {
        UUID userId = UUID.randomUUID();
        UUID accountId = UUID.randomUUID();
        givenUser(userId);
        givenAccount(accountId, userId, AccountType.CHECKING, "USD");

        TransactionResponse response = transactionService.create(
                requestWithPostDate(accountId, "-5.00", "USD", TransactionStatus.PENDING, LocalDate.of(2026, 11, 2)));

        assertThat(response.postDate()).isNull();
    }

    @Test
    void createPostedKeepsPostDate() {
        UUID userId = UUID.randomUUID();
        UUID accountId = UUID.randomUUID();
        LocalDate postDate = LocalDate.of(2026, 11, 2);
        givenUser(userId);
        givenAccount(accountId, userId, AccountType.CHECKING, "USD");

        TransactionResponse response = transactionService.create(
                requestWithPostDate(accountId, "-5.00", "USD", TransactionStatus.POSTED, postDate));

        assertThat(response.postDate()).isEqualTo(postDate);
    }

    @Test
    void createAcceptsOwnCategory() {
        UUID userId = UUID.randomUUID();
        UUID accountId = UUID.randomUUID();
        UUID categoryId = UUID.randomUUID();
        givenUser(userId);
        givenAccount(accountId, userId, AccountType.CHECKING, "USD");
        given(categoryRepository.existsByIdAndUserId(categoryId, userId)).willReturn(true);

        TransactionResponse response = transactionService.create(withCategory(
                request(accountId, "-5.00", "USD", TransactionStatus.POSTED), categoryId));

        assertThat(response.categoryId()).isEqualTo(categoryId);
        verify(transactionRepository).save(any(Transaction.class));
    }

    @Test
    void createLinksAnExpenseToABillOfTheUser() {
        UUID userId = UUID.randomUUID();
        UUID accountId = UUID.randomUUID();
        UUID billId = UUID.randomUUID();
        givenUser(userId);
        givenAccount(accountId, userId, AccountType.CHECKING, "USD");
        givenBill(billId, userId, "usd");

        TransactionResponse response = transactionService.create(withBill(
                request(accountId, "-45.00", "USD", TransactionStatus.PENDING), billId));

        assertThat(response.billId()).isEqualTo(billId);
        ArgumentCaptor<Transaction> saved = ArgumentCaptor.forClass(Transaction.class);
        verify(transactionRepository).save(saved.capture());
        assertThat(saved.getValue().getBillId()).isEqualTo(billId);
    }

    @Test
    void createRejectsABillThatIsNotTheUsers() {
        UUID userId = UUID.randomUUID();
        UUID accountId = UUID.randomUUID();
        UUID billId = UUID.randomUUID();
        givenUser(userId);
        givenAccount(accountId, userId, AccountType.CHECKING, "USD");
        given(billRepository.findByIdAndUserIdForShare(billId, userId)).willReturn(Optional.empty());

        assertThatThrownBy(() -> transactionService.create(withBill(
                request(accountId, "-45.00", "USD", TransactionStatus.POSTED), billId)))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("Bill not found");
        verify(transactionRepository, never()).save(any());
    }

    @ParameterizedTest
    @ValueSource(strings = {"45.00", "0.00"})
    void createRejectsAnIncomeOrZeroPayingABill(String amount) {
        UUID userId = UUID.randomUUID();
        UUID accountId = UUID.randomUUID();
        UUID billId = UUID.randomUUID();
        givenUser(userId);
        givenAccount(accountId, userId, AccountType.CHECKING, "USD");
        givenBill(billId, userId, "USD");

        assertThatThrownBy(() -> transactionService.create(withBill(
                request(accountId, amount, "USD", TransactionStatus.POSTED), billId)))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("Only an expense can pay a bill");
        verify(transactionRepository, never()).save(any());
    }

    @Test
    void createRejectsAPaymentInAnotherCurrencyThanTheBill() {
        UUID userId = UUID.randomUUID();
        UUID accountId = UUID.randomUUID();
        UUID billId = UUID.randomUUID();
        givenUser(userId);
        givenAccount(accountId, userId, AccountType.CHECKING, "EUR");
        givenBill(billId, userId, "USD");

        assertThatThrownBy(() -> transactionService.create(withBill(
                request(accountId, "-45.00", "EUR", TransactionStatus.POSTED), billId)))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("Transaction currency EUR does not match bill currency USD");
        verify(transactionRepository, never()).save(any());
    }

    @Test
    void createWithoutABillDoesNotReadBills() {
        UUID userId = UUID.randomUUID();
        UUID accountId = UUID.randomUUID();
        givenUser(userId);
        givenAccount(accountId, userId, AccountType.CHECKING, "USD");

        transactionService.create(request(accountId, "-45.00", "USD", TransactionStatus.POSTED));

        verifyNoInteractions(billRepository);
    }

    @Test
    void updateLinksAndUnlinksABill() {
        UUID userId = UUID.randomUUID();
        UUID accountId = UUID.randomUUID();
        UUID txnId = UUID.randomUUID();
        UUID billId = UUID.randomUUID();
        Transaction existing = txn(txnId, userId, accountId, "-45.00", TransactionStatus.PENDING);
        givenUser(userId);
        givenTxn(txnId, userId, Optional.of(existing));
        givenAccount(accountId, userId, AccountType.CHECKING, "USD");
        givenBill(billId, userId, "USD");
        given(transactionRepository.update(any(Transaction.class))).willReturn(1);
        TransactionRequest unlinked = request(accountId, "-45.00", "USD", TransactionStatus.PENDING);

        assertThat(transactionService.update(txnId, withBill(unlinked, billId)).billId()).isEqualTo(billId);
        assertThat(transactionService.update(txnId, unlinked).billId()).isNull(); // full replace

        ArgumentCaptor<Transaction> updated = ArgumentCaptor.forClass(Transaction.class);
        verify(transactionRepository, times(2)).update(updated.capture());
        assertThat(updated.getAllValues()).extracting(Transaction::getBillId).containsExactly(billId, null);
    }

    @Test
    void updateRejectsAnIncomePayingABill() {
        UUID userId = UUID.randomUUID();
        UUID accountId = UUID.randomUUID();
        UUID txnId = UUID.randomUUID();
        UUID billId = UUID.randomUUID();
        givenUser(userId);
        givenTxn(txnId, userId, Optional.of(txn(txnId, userId, accountId, "-45.00", TransactionStatus.PENDING)));
        givenAccount(accountId, userId, AccountType.CHECKING, "USD");
        givenBill(billId, userId, "USD");

        assertThatThrownBy(() -> transactionService.update(txnId, withBill(
                request(accountId, "45.00", "USD", TransactionStatus.PENDING), billId)))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("Only an expense can pay a bill");
        verify(transactionRepository, never()).update(any());
    }

    @Test
    void createThrowsWhenCategoryNotFoundForUser() {
        UUID userId = UUID.randomUUID();
        UUID accountId = UUID.randomUUID();
        UUID categoryId = UUID.randomUUID();
        givenUser(userId);
        givenAccount(accountId, userId, AccountType.CHECKING, "USD");
        given(categoryRepository.existsByIdAndUserId(categoryId, userId)).willReturn(false);

        assertThatThrownBy(() -> transactionService.create(withCategory(
                request(accountId, "-5.00", "USD", TransactionStatus.POSTED), categoryId)))
                .isInstanceOf(NotFoundException.class)
                .hasMessageContaining("Category not found");
        verify(transactionRepository, never()).save(any());
        verify(accountRepository, never()).adjustBalance(any(), any(), any());
    }

    @Test
    void updateThrowsWhenCategoryNotFoundForUser() {
        UUID userId = UUID.randomUUID();
        UUID accountId = UUID.randomUUID();
        UUID categoryId = UUID.randomUUID();
        UUID txnId = UUID.randomUUID();
        givenUser(userId);
        givenTxn(txnId, userId, Optional.of(
                txn(txnId, userId, accountId, "-50.00", TransactionStatus.PENDING)));
        givenAccount(accountId, userId, AccountType.CHECKING, "USD");
        given(categoryRepository.existsByIdAndUserId(categoryId, userId)).willReturn(false);

        assertThatThrownBy(() -> transactionService.update(txnId, withCategory(
                request(accountId, "-50.00", "USD", TransactionStatus.POSTED), categoryId)))
                .isInstanceOf(NotFoundException.class)
                .hasMessageContaining("Category not found");
        verify(transactionRepository, never()).update(any());
        verify(accountRepository, never()).adjustBalance(any(), any(), any());
    }

    @Test
    void updatePendingToPostedAppliesBalance() {
        UUID userId = UUID.randomUUID();
        UUID accountId = UUID.randomUUID();
        UUID txnId = UUID.randomUUID();
        LocalDate postDate = LocalDate.of(2026, 11, 2);
        Transaction existing = txn(txnId, userId, accountId, "-50.00", TransactionStatus.PENDING);
        givenUser(userId);
        givenTxn(txnId, userId, Optional.of(existing));
        givenAccount(accountId, userId, AccountType.CHECKING, "USD");
        given(transactionRepository.update(any(Transaction.class))).willReturn(1);

        TransactionResponse response = transactionService.update(txnId,
                requestWithPostDate(accountId, "-50.00", "USD", TransactionStatus.POSTED, postDate));

        assertThat(response.id()).isEqualTo(txnId);
        assertThat(response.status()).isEqualTo(TransactionStatus.POSTED);
        assertThat(response.postDate()).isEqualTo(postDate);
        assertThat(response.createdAt()).isEqualTo(existing.getCreatedAt());
        InOrder inOrder = inOrder(transactionRepository, accountRepository);
        inOrder.verify(transactionRepository).update(any(Transaction.class));
        inOrder.verify(accountRepository).adjustBalance(accountId, userId, new BigDecimal("-50.00"));
        verify(accountRepository).adjustBalance(any(), any(), any());
    }

    @Test
    void updatePostedToPendingReversesBalanceAndClearsPostDate() {
        UUID userId = UUID.randomUUID();
        UUID accountId = UUID.randomUUID();
        UUID txnId = UUID.randomUUID();
        givenUser(userId);
        givenTxn(txnId, userId, Optional.of(
                txn(txnId, userId, accountId, "-50.00", TransactionStatus.POSTED)));
        givenAccount(accountId, userId, AccountType.CHECKING, "USD");
        given(transactionRepository.update(any(Transaction.class))).willReturn(1);

        TransactionResponse response = transactionService.update(txnId,
                requestWithPostDate(accountId, "-50.00", "USD", TransactionStatus.PENDING, LocalDate.of(2026, 11, 2)));

        assertThat(response.postDate()).isNull();
        verify(accountRepository).adjustBalance(accountId, userId, new BigDecimal("50.00"));
        verify(accountRepository).adjustBalance(any(), any(), any());
    }

    @Test
    void updatePostedAmountChangeAdjustsByDifference() {
        UUID userId = UUID.randomUUID();
        UUID accountId = UUID.randomUUID();
        UUID txnId = UUID.randomUUID();
        givenUser(userId);
        givenTxn(txnId, userId, Optional.of(
                txn(txnId, userId, accountId, "-50.00", TransactionStatus.POSTED)));
        givenAccount(accountId, userId, AccountType.CHECKING, "USD");
        given(transactionRepository.update(any(Transaction.class))).willReturn(1);

        transactionService.update(txnId, request(accountId, "-80.00", "USD", TransactionStatus.POSTED));

        // The reversal (+50) and the new amount (-80) are netted into one change.
        verify(accountRepository).adjustBalance(accountId, userId, new BigDecimal("-30.00"));
        verify(accountRepository).adjustBalance(any(), any(), any());
    }

    @Test
    void updatePostedWithoutBalanceChangeDoesNotAdjust() {
        UUID userId = UUID.randomUUID();
        UUID accountId = UUID.randomUUID();
        UUID txnId = UUID.randomUUID();
        givenUser(userId);
        givenTxn(txnId, userId, Optional.of(
                txn(txnId, userId, accountId, "-50.00", TransactionStatus.POSTED)));
        givenAccount(accountId, userId, AccountType.CHECKING, "USD");
        given(transactionRepository.update(any(Transaction.class))).willReturn(1);

        transactionService.update(txnId, request(accountId, "-50.00", "USD", TransactionStatus.POSTED, "new"));

        verify(accountRepository, never()).adjustBalance(any(), any(), any());
    }

    @Test
    void updateRejectsTransferLegWithConflict() {
        UUID userId = UUID.randomUUID();
        UUID accountId = UUID.randomUUID();
        UUID txnId = UUID.randomUUID();
        givenUser(userId);
        Transaction leg = txn(txnId, userId, accountId, "-50.00", TransactionStatus.POSTED);
        leg.setTransferId(UUID.randomUUID());
        givenTxn(txnId, userId, Optional.of(leg));

        assertThatThrownBy(() -> transactionService.update(
                txnId, request(accountId, "-80.00", "USD", TransactionStatus.POSTED)))
                .isInstanceOf(ConflictException.class)
                .hasMessageContaining("part of a transfer");

        verify(transactionRepository, never()).update(any());
        verify(accountRepository, never()).adjustBalance(any(), any(), any());
    }

    @Test
    void updateAndDeleteRejectLoanPaymentPartWithConflict() {
        UUID userId = UUID.randomUUID();
        UUID accountId = UUID.randomUUID();
        UUID txnId = UUID.randomUUID();
        givenUser(userId);
        Transaction part = txn(txnId, userId, accountId, "-50.00", TransactionStatus.POSTED);
        part.setLoanPaymentId(UUID.randomUUID());
        givenTxn(txnId, userId, Optional.of(part));

        assertThatThrownBy(() -> transactionService.update(
                txnId, request(accountId, "-80.00", "USD", TransactionStatus.POSTED)))
                .isInstanceOf(ConflictException.class)
                .hasMessageContaining("part of a loan payment");
        assertThatThrownBy(() -> transactionService.delete(txnId))
                .isInstanceOf(ConflictException.class)
                .hasMessageContaining("part of a loan payment");

        verify(transactionRepository, never()).update(any());
        verify(transactionRepository, never()).deleteByIdAndUserId(any(), any());
        verify(accountRepository, never()).adjustBalance(any(), any(), any());
    }

    @Test
    void deleteRejectsTransferLegWithConflict() {
        UUID userId = UUID.randomUUID();
        UUID txnId = UUID.randomUUID();
        givenUser(userId);
        Transaction leg = txn(txnId, userId, UUID.randomUUID(), "50.00", TransactionStatus.POSTED);
        leg.setTransferId(UUID.randomUUID());
        givenTxn(txnId, userId, Optional.of(leg));

        assertThatThrownBy(() -> transactionService.delete(txnId))
                .isInstanceOf(ConflictException.class);

        verify(transactionRepository, never()).deleteByIdAndUserId(any(), any());
        verify(accountRepository, never()).adjustBalance(any(), any(), any());
    }

    @Test
    void updatePostedToAnotherAccountMovesBalance() {
        UUID userId = UUID.randomUUID();
        UUID oldAccountId = UUID.randomUUID();
        UUID newAccountId = UUID.randomUUID();
        UUID txnId = UUID.randomUUID();
        givenUser(userId);
        givenTxn(txnId, userId, Optional.of(
                txn(txnId, userId, oldAccountId, "-50.00", TransactionStatus.POSTED)));
        givenAccount(newAccountId, userId, AccountType.CHECKING, "USD");
        given(transactionRepository.update(any(Transaction.class))).willReturn(1);

        transactionService.update(txnId, request(newAccountId, "-50.00", "USD", TransactionStatus.POSTED));

        verify(accountRepository).adjustBalance(oldAccountId, userId, new BigDecimal("50.00"));
        verify(accountRepository).adjustBalance(newAccountId, userId, new BigDecimal("-50.00"));
    }

    @Test
    void updatePendingToPendingDoesNotChangeBalance() {
        UUID userId = UUID.randomUUID();
        UUID accountId = UUID.randomUUID();
        UUID txnId = UUID.randomUUID();
        givenUser(userId);
        givenTxn(txnId, userId, Optional.of(
                txn(txnId, userId, accountId, "-50.00", TransactionStatus.PENDING)));
        givenAccount(accountId, userId, AccountType.CHECKING, "USD");
        given(transactionRepository.update(any(Transaction.class))).willReturn(1);

        transactionService.update(txnId, request(accountId, "-70.00", "USD", TransactionStatus.PENDING));

        verify(transactionRepository).update(any(Transaction.class));
        verify(accountRepository, never()).adjustBalance(any(), any(), any());
    }

    @Test
    void updateThrowsWhenTransactionNotFoundForUser() {
        UUID userId = UUID.randomUUID();
        UUID txnId = UUID.randomUUID();
        givenUser(userId);
        givenTxn(txnId, userId, Optional.empty());

        assertThatThrownBy(() -> transactionService.update(txnId,
                request(UUID.randomUUID(), "-5.00", "USD", TransactionStatus.POSTED)))
                .isInstanceOf(NotFoundException.class)
                .hasMessageContaining("Transaction not found");
        verify(transactionRepository, never()).update(any());
        verify(accountRepository, never()).adjustBalance(any(), any(), any());
    }

    @Test
    void updateThrowsWhenAccountNotFoundForUser() {
        UUID userId = UUID.randomUUID();
        UUID accountId = UUID.randomUUID();
        UUID txnId = UUID.randomUUID();
        givenUser(userId);
        givenTxn(txnId, userId, Optional.of(
                txn(txnId, userId, UUID.randomUUID(), "-50.00", TransactionStatus.POSTED)));

        assertThatThrownBy(() -> transactionService.update(txnId,
                request(accountId, "-5.00", "USD", TransactionStatus.POSTED)))
                .isInstanceOf(NotFoundException.class)
                .hasMessageContaining("Account not found");
        verify(transactionRepository, never()).update(any());
        verify(accountRepository, never()).adjustBalance(any(), any(), any());
    }

    @Test
    void updateThrowsWhenCurrencyDoesNotMatchAccount() {
        UUID userId = UUID.randomUUID();
        UUID accountId = UUID.randomUUID();
        UUID txnId = UUID.randomUUID();
        givenUser(userId);
        givenTxn(txnId, userId, Optional.of(
                txn(txnId, userId, accountId, "-50.00", TransactionStatus.PENDING)));
        givenAccount(accountId, userId, AccountType.CHECKING, "USD");

        assertThatThrownBy(() -> transactionService.update(txnId,
                request(accountId, "-5.00", "EUR", TransactionStatus.POSTED)))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("EUR");
        verify(transactionRepository, never()).update(any());
        verify(accountRepository, never()).adjustBalance(any(), any(), any());
    }

    @Test
    void updateThrowsWhenPostedWithoutPostDate() {
        UUID userId = UUID.randomUUID();
        UUID accountId = UUID.randomUUID();
        UUID txnId = UUID.randomUUID();
        givenUser(userId);
        givenTxn(txnId, userId, Optional.of(
                txn(txnId, userId, accountId, "-50.00", TransactionStatus.PENDING)));
        givenAccount(accountId, userId, AccountType.CHECKING, "USD");

        assertThatThrownBy(() -> transactionService.update(txnId,
                requestWithPostDate(accountId, "-50.00", "USD", TransactionStatus.POSTED, null)))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("Posted date is required");
        verify(transactionRepository, never()).update(any());
        verify(accountRepository, never()).adjustBalance(any(), any(), any());
    }

    @Test
    void updateThrowsWhenRowDisappearsBeforeUpdate() {
        UUID userId = UUID.randomUUID();
        UUID accountId = UUID.randomUUID();
        UUID txnId = UUID.randomUUID();
        givenUser(userId);
        givenTxn(txnId, userId, Optional.of(
                txn(txnId, userId, accountId, "-50.00", TransactionStatus.POSTED)));
        givenAccount(accountId, userId, AccountType.CHECKING, "USD");
        given(transactionRepository.update(any(Transaction.class))).willReturn(0);

        assertThatThrownBy(() -> transactionService.update(txnId,
                request(accountId, "-50.00", "USD", TransactionStatus.POSTED)))
                .isInstanceOf(NotFoundException.class)
                .hasMessageContaining("Transaction not found");
        verify(accountRepository, never()).adjustBalance(any(), any(), any());
    }

    @Test
    void deleteIsNoOpWhenRowDisappearsBeforeDelete() {
        UUID userId = UUID.randomUUID();
        UUID txnId = UUID.randomUUID();
        givenUser(userId);
        givenTxn(txnId, userId, Optional.of(
                txn(txnId, userId, UUID.randomUUID(), "-50.00", TransactionStatus.POSTED)));
        given(transactionRepository.deleteByIdAndUserId(txnId, userId)).willReturn(0);

        transactionService.delete(txnId);

        verify(accountRepository, never()).adjustBalance(any(), any(), any());
    }

    @Test
    void deletePostedReversesBalance() {
        UUID userId = UUID.randomUUID();
        UUID accountId = UUID.randomUUID();
        UUID txnId = UUID.randomUUID();
        givenUser(userId);
        givenTxn(txnId, userId, Optional.of(
                txn(txnId, userId, accountId, "-50.00", TransactionStatus.POSTED)));
        given(transactionRepository.deleteByIdAndUserId(txnId, userId)).willReturn(1);

        transactionService.delete(txnId);

        verify(transactionRepository).deleteByIdAndUserId(eq(txnId), eq(userId));
        verify(accountRepository).adjustBalance(accountId, userId, new BigDecimal("50.00"));
    }

    @Test
    void deletePendingDoesNotChangeBalance() {
        UUID userId = UUID.randomUUID();
        UUID txnId = UUID.randomUUID();
        givenUser(userId);
        givenTxn(txnId, userId, Optional.of(
                txn(txnId, userId, UUID.randomUUID(), "-50.00", TransactionStatus.PENDING)));
        given(transactionRepository.deleteByIdAndUserId(txnId, userId)).willReturn(1);

        transactionService.delete(txnId);

        verify(transactionRepository).deleteByIdAndUserId(eq(txnId), eq(userId));
        verify(accountRepository, never()).adjustBalance(any(), any(), any());
    }

    @Test
    void deleteIsNoOpWhenTransactionNotFoundForUser() {
        UUID userId = UUID.randomUUID();
        UUID txnId = UUID.randomUUID();
        givenUser(userId);
        givenTxn(txnId, userId, Optional.empty());

        transactionService.delete(txnId);

        verify(transactionRepository, never()).deleteByIdAndUserId(any(), any());
        verify(accountRepository, never()).adjustBalance(any(), any(), any());
    }

    private void givenUser(UUID userId) {
        given(authFacade.currentUser()).willReturn(new CurrentUser(userId, "user@example.com"));
    }

    @Test
    void updateLocksAccountsInIdOrderBeforeTheRow() {
        UUID userId = UUID.randomUUID();
        UUID oldAccountId = new UUID(0, 2);
        UUID newAccountId = new UUID(0, 1);
        UUID txnId = UUID.randomUUID();
        givenUser(userId);
        givenTxn(txnId, userId, Optional.of(txn(txnId, userId, oldAccountId, "-50.00", TransactionStatus.POSTED)));
        givenAccount(newAccountId, userId, AccountType.CHECKING, "USD");
        given(transactionRepository.update(any(Transaction.class))).willReturn(1);

        transactionService.update(txnId, request(newAccountId, "-50.00", "USD", TransactionStatus.POSTED));

        InOrder inOrder = inOrder(transactionRepository, accountRepository);
        inOrder.verify(transactionRepository).findByIdAndUserId(txnId, userId);
        inOrder.verify(accountRepository).findByIdAndUserIdForUpdate(newAccountId, userId);
        inOrder.verify(accountRepository).findByIdAndUserIdForUpdate(oldAccountId, userId);
        inOrder.verify(transactionRepository).findByIdAndUserIdForUpdate(txnId, userId);
        inOrder.verify(transactionRepository).update(any(Transaction.class));
        verify(accountRepository, never()).findByIdAndUserId(any(), any());
    }

    @Test
    void deleteLocksTheAccountBeforeTheRow() {
        UUID userId = UUID.randomUUID();
        UUID accountId = UUID.randomUUID();
        UUID txnId = UUID.randomUUID();
        givenUser(userId);
        givenTxn(txnId, userId, Optional.of(txn(txnId, userId, accountId, "-50.00", TransactionStatus.POSTED)));
        given(transactionRepository.deleteByIdAndUserId(txnId, userId)).willReturn(1);

        transactionService.delete(txnId);

        InOrder inOrder = inOrder(transactionRepository, accountRepository);
        inOrder.verify(transactionRepository).findByIdAndUserId(txnId, userId);
        inOrder.verify(accountRepository).findByIdAndUserIdForUpdate(accountId, userId);
        inOrder.verify(transactionRepository).findByIdAndUserIdForUpdate(txnId, userId);
        inOrder.verify(transactionRepository).deleteByIdAndUserId(txnId, userId);
        inOrder.verify(accountRepository).adjustBalance(accountId, userId, new BigDecimal("50.00"));
    }

    @Test
    void updateAndDeleteConflictWhenTheTransactionMovedBeforeTheLock() {
        UUID userId = UUID.randomUUID();
        UUID accountId = UUID.randomUUID();
        UUID movedTo = UUID.randomUUID();
        UUID txnId = UUID.randomUUID();
        givenUser(userId);
        given(transactionRepository.findByIdAndUserId(txnId, userId)).willReturn(
                Optional.of(txn(txnId, userId, accountId, "-50.00", TransactionStatus.POSTED)));
        given(transactionRepository.findByIdAndUserIdForUpdate(txnId, userId)).willReturn(
                Optional.of(txn(txnId, userId, movedTo, "-50.00", TransactionStatus.POSTED)));

        assertThatThrownBy(() -> transactionService.update(txnId,
                request(accountId, "-50.00", "USD", TransactionStatus.POSTED)))
                .isInstanceOf(ConflictException.class)
                .hasMessage("This transaction was changed at the same time; please try again");
        assertThatThrownBy(() -> transactionService.delete(txnId))
                .isInstanceOf(ConflictException.class)
                .hasMessage("This transaction was changed at the same time; please try again");

        verify(transactionRepository, never()).update(any());
        verify(transactionRepository, never()).deleteByIdAndUserId(any(), any());
        verify(accountRepository, never()).adjustBalance(any(), any(), any());
    }

    @Test
    void updateGoesAheadWhenTheTransactionMovedToTheRequestedAccountBeforeTheLock() {
        UUID userId = UUID.randomUUID();
        UUID oldAccountId = UUID.randomUUID();
        UUID newAccountId = UUID.randomUUID();
        UUID txnId = UUID.randomUUID();
        givenUser(userId);
        // Someone else made the same move first: the row is on the new account, which is locked too.
        given(transactionRepository.findByIdAndUserId(txnId, userId)).willReturn(
                Optional.of(txn(txnId, userId, oldAccountId, "-50.00", TransactionStatus.POSTED)));
        given(transactionRepository.findByIdAndUserIdForUpdate(txnId, userId)).willReturn(
                Optional.of(txn(txnId, userId, newAccountId, "-50.00", TransactionStatus.POSTED)));
        givenAccount(newAccountId, userId, AccountType.CHECKING, "USD");
        given(transactionRepository.update(any(Transaction.class))).willReturn(1);

        transactionService.update(txnId, request(newAccountId, "-80.00", "USD", TransactionStatus.POSTED));

        verify(transactionRepository).update(any(Transaction.class));
        verify(accountRepository).adjustBalance(newAccountId, userId, new BigDecimal("-30.00"));
        verify(accountRepository).adjustBalance(any(), any(), any());
    }

    @Test
    void updateAndDeleteTreatARowGoneBeforeTheLockAsMissing() {
        UUID userId = UUID.randomUUID();
        UUID accountId = UUID.randomUUID();
        UUID txnId = UUID.randomUUID();
        givenUser(userId);
        given(transactionRepository.findByIdAndUserId(txnId, userId)).willReturn(
                Optional.of(txn(txnId, userId, accountId, "-50.00", TransactionStatus.POSTED)));

        assertThatThrownBy(() -> transactionService.update(txnId,
                request(accountId, "-50.00", "USD", TransactionStatus.POSTED)))
                .isInstanceOf(NotFoundException.class)
                .hasMessage("Transaction not found");
        transactionService.delete(txnId);

        verify(transactionRepository, never()).update(any());
        verify(transactionRepository, never()).deleteByIdAndUserId(any(), any());
        verify(accountRepository, never()).adjustBalance(any(), any(), any());
    }

    /** The unlocked read and, when the transaction is found, the locked one return {@code txn}. */
    private void givenTxn(UUID txnId, UUID userId, Optional<Transaction> txn) {
        given(transactionRepository.findByIdAndUserId(txnId, userId)).willReturn(txn);
        if (txn.isPresent()) {
            given(transactionRepository.findByIdAndUserIdForUpdate(txnId, userId)).willReturn(txn);
        }
    }

    /** Create, update and delete all read the account locked. */
    private void givenAccount(UUID accountId, UUID userId, AccountType type, String currency) {
        Account account = Account.builder()
                .id(accountId)
                .userId(userId)
                .name("Acc")
                .type(type)
                .currency(currency)
                .currentBalance(BigDecimal.ZERO)
                .createdAt(Instant.now())
                .build();
        lenient().when(accountRepository.findByIdAndUserIdForUpdate(accountId, userId))
                .thenReturn(Optional.of(account));
    }

    private static TransactionRequest request(UUID accountId, String amount, String currency,
            TransactionStatus status) {
        return request(accountId, amount, currency, status, "desc");
    }

    private static TransactionRequest requestWithPostDate(
            UUID accountId, String amount, String currency, TransactionStatus status, LocalDate postDate) {
        return new TransactionRequest(
                accountId, null, LocalDate.of(2026, 11, 1), postDate, new BigDecimal(amount), currency, "desc",
                "merchant", status, null);
    }

    private static TransactionRequest request(
            UUID accountId, String amount, String currency, TransactionStatus status, String description) {
        return new TransactionRequest(
                accountId,
                null,
                LocalDate.now(),
                LocalDate.now(),
                new BigDecimal(amount),
                currency,
                description,
                "merchant",
                status, null
        );
    }

    private void givenBill(UUID billId, UUID userId, String currency) {
        given(billRepository.findByIdAndUserIdForShare(billId, userId)).willReturn(Optional.of(Bill.builder()
                .id(billId)
                .userId(userId)
                .name("Phone")
                .dueDay(15)
                .expectedAmount(new BigDecimal("45.00"))
                .currency(currency)
                .createdAt(Instant.now())
                .build()));
    }

    private static TransactionRequest withBill(TransactionRequest r, UUID billId) {
        return new TransactionRequest(r.accountId(), r.categoryId(), r.transactionDate(), r.postDate(), r.amount(),
                r.currency(), r.description(), r.merchant(), r.status(), billId);
    }

    private static TransactionRequest withCategory(TransactionRequest r, UUID categoryId) {
        return new TransactionRequest(r.accountId(), categoryId, r.transactionDate(), r.postDate(), r.amount(),
                r.currency(), r.description(), r.merchant(), r.status(), null);
    }

    private static Transaction txn(UUID id, UUID userId, UUID accountId, String amount, TransactionStatus status) {
        return new Transaction(
                id,
                userId,
                accountId,
                null,
                LocalDate.now(),
                null,
                new BigDecimal(amount),
                "USD",
                "desc",
                null,
                status,
                Instant.now(),
                null,
                null,
                null, null
        );
    }
}
