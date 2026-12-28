package com.github.aliandr13.zenmo.account;

import com.github.aliandr13.zenmo.account.dto.AccountPatchRequest;
import com.github.aliandr13.zenmo.account.dto.AccountRequest;
import com.github.aliandr13.zenmo.account.dto.AccountResponse;
import com.github.aliandr13.zenmo.bill.BillRepository;
import com.github.aliandr13.zenmo.common.ConflictException;
import com.github.aliandr13.zenmo.common.NotFoundException;
import com.github.aliandr13.zenmo.loan.LoanPaymentRepository;
import com.github.aliandr13.zenmo.loan.LoanTotals;
import com.github.aliandr13.zenmo.security.AuthFacade;
import com.github.aliandr13.zenmo.security.CurrentUser;
import com.github.aliandr13.zenmo.statement.PaidStatement;
import com.github.aliandr13.zenmo.statement.Statement;
import com.github.aliandr13.zenmo.statement.StatementRepository;
import com.github.aliandr13.zenmo.statement.StatementStatus;
import com.github.aliandr13.zenmo.transaction.TransactionRepository;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.DuplicateKeyException;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.entry;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.willThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;

@ExtendWith(MockitoExtension.class)
class AccountServiceTest {

    @Mock
    private AccountRepository accountRepository;

    @Mock
    private TransactionRepository transactionRepository;

    @Mock
    private StatementRepository statementRepository;

    @Mock
    private LoanPaymentRepository loanPaymentRepository;

    @Mock
    private BillRepository billRepository;

    @Mock
    private AuthFacade authFacade;

    private AccountService accountService;

    @BeforeEach
    void setUp() {
        accountService = new AccountService(accountRepository, transactionRepository, statementRepository,
                loanPaymentRepository, billRepository, authFacade,
                Clock.fixed(Instant.parse("2026-12-07T12:00:00Z"), ZoneOffset.UTC));
    }

    @Test
    void listReturnsAccountsForCurrentUser() {
        UUID userId = UUID.randomUUID();
        given(authFacade.currentUser()).willReturn(new CurrentUser(userId, "user@example.com"));

        Account account = Account.builder()
                .id(UUID.randomUUID())
                .userId(userId)
                .name("Main")
                .type(AccountType.CHECKING)
                .currency("USD")
                .creditLimit(null)
                .currentBalance(BigDecimal.ZERO)
                .paymentDueDay(null)
                .closingDay(null)
                .archived(false)
                .createdAt(Instant.now())
                .build();
        given(accountRepository.findByUserIdOrderByCreatedDesc(userId)).willReturn(List.of(account));

        List<AccountResponse> result = accountService.list();

        assertThat(result).hasSize(1);
        assertThat(result.getFirst().id()).isEqualTo(account.getId());
        assertThat(result.getFirst().pendingTotal()).isEqualByComparingTo(BigDecimal.ZERO);
    }

    @Test
    void listAddsPendingTotalsPerAccount() {
        UUID userId = UUID.randomUUID();
        given(authFacade.currentUser()).willReturn(new CurrentUser(userId, "user@example.com"));
        Account withPending = account(userId, "Card");
        Account withoutPending = account(userId, "Cash");
        given(accountRepository.findByUserIdOrderByCreatedDesc(userId))
                .willReturn(List.of(withPending, withoutPending));
        given(transactionRepository.sumPendingByAccountForUserId(userId))
                .willReturn(Map.of(withPending.getId(), new BigDecimal("-85.20")));

        List<AccountResponse> result = accountService.list();

        assertThat(result.get(0).pendingTotal()).isEqualByComparingTo("-85.20");
        assertThat(result.get(1).pendingTotal()).isEqualByComparingTo(BigDecimal.ZERO);
    }

    private static Account account(UUID userId, String name) {
        return Account.builder()
                .id(UUID.randomUUID())
                .userId(userId)
                .name(name)
                .type(AccountType.CHECKING)
                .currency("USD")
                .currentBalance(BigDecimal.ZERO)
                .archived(false)
                .createdAt(Instant.now())
                .build();
    }

    @Test
    void getReturnsAccountForCurrentUser() {
        UUID userId = UUID.randomUUID();
        UUID accountId = UUID.randomUUID();
        given(authFacade.currentUser()).willReturn(new CurrentUser(userId, "user@example.com"));

        Account account = Account.builder()
                .id(accountId)
                .userId(userId)
                .name("Main")
                .type(AccountType.CHECKING)
                .currency("USD")
                .creditLimit(null)
                .currentBalance(BigDecimal.ZERO)
                .paymentDueDay(null)
                .closingDay(null)
                .archived(false)
                .createdAt(Instant.now())
                .build();
        given(accountRepository.findByIdAndUserId(accountId, userId)).willReturn(Optional.of(account));
        given(transactionRepository.sumPendingByUserIdAndAccountId(userId, accountId))
                .willReturn(new BigDecimal("-12.50"));

        AccountResponse response = accountService.get(accountId);

        assertThat(response.id()).isEqualTo(accountId);
        assertThat(response.name()).isEqualTo("Main");
        assertThat(response.pendingTotal()).isEqualByComparingTo("-12.50");
    }

    @Test
    void getThrowsWhenAccountNotFound() {
        UUID userId = UUID.randomUUID();
        UUID accountId = UUID.randomUUID();
        given(authFacade.currentUser()).willReturn(new CurrentUser(userId, "user@example.com"));
        given(accountRepository.findByIdAndUserId(accountId, userId)).willReturn(Optional.empty());

        assertThatThrownBy(() -> accountService.get(accountId))
                .isInstanceOf(NotFoundException.class)
                .hasMessageContaining("Account not found");
    }

    @Test
    void createPersistsNewAccountForCurrentUser() {
        UUID userId = UUID.randomUUID();
        given(authFacade.currentUser()).willReturn(new CurrentUser(userId, "user@example.com"));

        AccountRequest request =
                new AccountRequest("  Main ", AccountType.CHECKING, "USD", null, null, null, null);

        AccountResponse response = accountService.create(request);

        assertThat(response.name()).isEqualTo("Main");
        assertThat(response.type()).isEqualTo(AccountType.CHECKING);
        assertThat(response.currency()).isEqualTo("USD");
        assertThat(response.currentBalance()).isEqualByComparingTo(BigDecimal.ZERO);
        assertThat(response.statementBalance()).isEqualByComparingTo(BigDecimal.ZERO);
        assertThat(response.pendingTotal()).isEqualByComparingTo(BigDecimal.ZERO);
        ArgumentCaptor<Account> captor = ArgumentCaptor.forClass(Account.class);
        verify(accountRepository).save(captor.capture());
        assertThat(captor.getValue().getName()).isEqualTo("Main");
    }

    @Test
    void createUsesProvidedBalancesWhenSet() {
        UUID userId = UUID.randomUUID();
        given(authFacade.currentUser()).willReturn(new CurrentUser(userId, "user@example.com"));

        AccountRequest request = new AccountRequest(
                "Main",
                AccountType.CHECKING,
                "USD",
                null,
                new BigDecimal("10.00"),
                null,
                null);

        AccountResponse response = accountService.create(request);

        assertThat(response.currentBalance()).isEqualByComparingTo("10.00");
        verify(accountRepository).save(any(Account.class));
    }

    private static final AccountPatchRequest EMPTY_PATCH =
            new AccountPatchRequest(null, null, null, null, null, null, null);

    private Account checking(UUID accountId, UUID userId) {
        return Account.builder()
                .id(accountId)
                .userId(userId)
                .name("Old")
                .type(AccountType.CHECKING)
                .currency("USD")
                .currentBalance(new BigDecimal("50.00"))
                .archived(false)
                .createdAt(Instant.parse("2024-01-01T00:00:00Z"))
                .build();
    }

    private Account credit(UUID accountId, UUID userId) {
        return checking(accountId, userId).toBuilder()
                .type(AccountType.CREDIT)
                .creditLimit(new BigDecimal("1000.00"))
                .paymentDueDay(10)
                .closingDay(5)
                .build();
    }

    /** Stubs the current user and the locked read of {@code existing}; returns the user id. */
    private UUID givenExisting(Account existing) {
        given(authFacade.currentUser()).willReturn(new CurrentUser(existing.getUserId(), "user@example.com"));
        given(accountRepository.findByIdAndUserIdForUpdate(existing.getId(), existing.getUserId()))
                .willReturn(Optional.of(existing));
        return existing.getUserId();
    }

    @SuppressWarnings("unchecked")
    private Map<AccountColumn, Object> capturedChanges(UUID accountId, UUID userId) {
        ArgumentCaptor<Map<AccountColumn, Object>> captor = ArgumentCaptor.forClass(Map.class);
        verify(accountRepository).updateColumns(eq(accountId), eq(userId), captor.capture());
        return captor.getValue();
    }

    @Test
    void updateWritesOnlyChangedColumns() {
        UUID accountId = UUID.randomUUID();
        UUID userId = givenExisting(checking(accountId, UUID.randomUUID()));
        given(accountRepository.updateColumns(eq(accountId), eq(userId), any())).willReturn(1);
        given(transactionRepository.sumPendingByUserIdAndAccountId(userId, accountId))
                .willReturn(new BigDecimal("-7.00"));

        AccountResponse response = accountService.update(accountId,
                new AccountPatchRequest(" New  ", AccountType.SAVINGS, "EUR", null, null, null, null));

        assertThat(capturedChanges(accountId, userId)).containsExactly(
                entry(AccountColumn.NAME, "New"),
                entry(AccountColumn.TYPE, AccountType.SAVINGS),
                entry(AccountColumn.CURRENCY, "EUR"));
        assertThat(response.name()).isEqualTo("New");
        assertThat(response.type()).isEqualTo(AccountType.SAVINGS);
        assertThat(response.currency()).isEqualTo("EUR");
        assertThat(response.currentBalance()).isEqualByComparingTo("50.00");
        assertThat(response.lastStatement()).isNull();
        assertThat(response.statementMissing()).isFalse();
        assertThat(response.pendingTotal()).isEqualByComparingTo("-7.00");
        assertThat(response.createdAt()).isEqualTo(Instant.parse("2024-01-01T00:00:00Z"));
        verify(billRepository).existsByAccountIdWithOtherCurrency(userId, accountId, "EUR");
    }

    @Test
    void updateOfCurrencyIsConflictWhileBillsUseTheOldOne() {
        UUID accountId = UUID.randomUUID();
        UUID userId = givenExisting(checking(accountId, UUID.randomUUID()));
        given(billRepository.existsByAccountIdWithOtherCurrency(userId, accountId, "EUR")).willReturn(true);

        assertThatThrownBy(() -> accountService.update(accountId,
                new AccountPatchRequest(null, null, "EUR", null, null, null, null)))
                .isInstanceOf(ConflictException.class)
                .hasMessage("Bills paid from this account use USD; change or unlink them before changing the currency");
        verify(accountRepository, never()).updateColumns(any(), any(), any());
    }

    @Test
    void updateOfCurrencyCaseOnlyWritesNothing() {
        UUID accountId = UUID.randomUUID();
        givenExisting(checking(accountId, UUID.randomUUID()));

        AccountResponse response = accountService.update(accountId,
                new AccountPatchRequest(null, null, " usd ", null, null, null, null));

        assertThat(response.currency()).isEqualTo("USD");
        verify(accountRepository, never()).updateColumns(any(), any(), any());
        verifyNoInteractions(billRepository);
    }

    @Test
    void updateStoresCurrencyTrimmedInCapitals() {
        UUID accountId = UUID.randomUUID();
        UUID userId = givenExisting(checking(accountId, UUID.randomUUID()));
        given(accountRepository.updateColumns(eq(accountId), eq(userId), any())).willReturn(1);

        accountService.update(accountId, new AccountPatchRequest(null, null, " eur ", null, null, null, null));

        assertThat(capturedChanges(accountId, userId)).containsOnly(Map.entry(AccountColumn.CURRENCY, "EUR"));
    }

    @Test
    void updateAppliesBalancesWhenProvided() {
        UUID accountId = UUID.randomUUID();
        UUID userId = givenExisting(checking(accountId, UUID.randomUUID()));
        given(accountRepository.updateColumns(eq(accountId), eq(userId), any())).willReturn(1);

        accountService.update(accountId, new AccountPatchRequest(
                null, null, null, null, new BigDecimal("12.34"), null, null));

        assertThat(capturedChanges(accountId, userId)).containsOnlyKeys(AccountColumn.CURRENT_BALANCE);
    }

    @Test
    void updateWithoutChangesWritesNothing() {
        UUID accountId = UUID.randomUUID();
        UUID userId = givenExisting(checking(accountId, UUID.randomUUID()));
        given(transactionRepository.sumPendingByUserIdAndAccountId(userId, accountId)).willReturn(BigDecimal.ZERO);

        // Same values as stored: amounts with another scale and a name with spaces around it are not changes.
        AccountResponse response = accountService.update(accountId, new AccountPatchRequest(
                " Old ", AccountType.CHECKING, "USD", null, new BigDecimal("50"), null,
                null));

        assertThat(response.name()).isEqualTo("Old");
        verify(accountRepository, never()).updateColumns(any(), any(), any());
        assertThat(accountService.update(accountId, EMPTY_PATCH).name()).isEqualTo("Old");
        verify(accountRepository, never()).updateColumns(any(), any(), any());
    }

    @Test
    void updateChangesNameCase() {
        UUID accountId = UUID.randomUUID();
        UUID userId = givenExisting(checking(accountId, UUID.randomUUID()));
        given(accountRepository.updateColumns(eq(accountId), eq(userId), any())).willReturn(1);

        accountService.update(accountId, new AccountPatchRequest("OLD", null, null, null, null, null, null));

        assertThat(capturedChanges(accountId, userId)).containsExactly(entry(AccountColumn.NAME, "OLD"));
    }

    @Test
    void updateOfOneCreditDayKeepsTheOther() {
        UUID accountId = UUID.randomUUID();
        UUID userId = givenExisting(credit(accountId, UUID.randomUUID()));
        given(accountRepository.updateColumns(eq(accountId), eq(userId), any())).willReturn(1);

        AccountResponse response = accountService.update(accountId,
                new AccountPatchRequest(null, null, null, null, null, null, 20));

        assertThat(capturedChanges(accountId, userId)).containsExactly(entry(AccountColumn.CLOSING_DAY, 20));
        assertThat(response.paymentDueDay()).isEqualTo(10);
        assertThat(response.creditLimit()).isEqualByComparingTo("1000.00");
    }

    @Test
    void updateToCreditNeedsBothDays() {
        UUID accountId = UUID.randomUUID();
        givenExisting(checking(accountId, UUID.randomUUID()));

        assertThatThrownBy(() -> accountService.update(accountId,
                new AccountPatchRequest(null, AccountType.CREDIT, null, null, null, 10, null)))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("CREDIT accounts require paymentDueDay and closingDay");
        verify(accountRepository, never()).updateColumns(any(), any(), any());
    }

    @Test
    void updateToCreditWritesTypeLimitAndDays() {
        UUID accountId = UUID.randomUUID();
        UUID userId = givenExisting(checking(accountId, UUID.randomUUID()));
        given(accountRepository.updateColumns(eq(accountId), eq(userId), any())).willReturn(1);

        accountService.update(accountId, new AccountPatchRequest(
                null, AccountType.CREDIT, null, new BigDecimal("500"), null, 1, 31));

        assertThat(capturedChanges(accountId, userId)).containsExactly(
                entry(AccountColumn.TYPE, AccountType.CREDIT),
                entry(AccountColumn.CREDIT_LIMIT, new BigDecimal("500")),
                entry(AccountColumn.PAYMENT_DUE_DAY, 1),
                entry(AccountColumn.CLOSING_DAY, 31));
    }

    @Test
    void updateLeavingCreditClearsLimitAndDays() {
        UUID accountId = UUID.randomUUID();
        UUID userId = givenExisting(credit(accountId, UUID.randomUUID()));
        given(accountRepository.updateColumns(eq(accountId), eq(userId), any())).willReturn(1);

        AccountResponse response = accountService.update(accountId,
                new AccountPatchRequest(null, AccountType.CHECKING, null, null, null, null, null));

        Map<AccountColumn, Object> changes = capturedChanges(accountId, userId);
        assertThat(changes).containsOnlyKeys(AccountColumn.TYPE, AccountColumn.CREDIT_LIMIT,
                AccountColumn.PAYMENT_DUE_DAY, AccountColumn.CLOSING_DAY);
        assertThat(changes.get(AccountColumn.TYPE)).isEqualTo(AccountType.CHECKING);
        assertThat(changes.get(AccountColumn.CREDIT_LIMIT)).isNull();
        assertThat(changes.get(AccountColumn.PAYMENT_DUE_DAY)).isNull();
        assertThat(changes.get(AccountColumn.CLOSING_DAY)).isNull();
        assertThat(response.creditLimit()).isNull();
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "   ", "\u001F", " \t\n "})
    void updateRejectsNameThatIsEmptyAfterTrim(String name) {
        UUID accountId = UUID.randomUUID();
        givenExisting(checking(accountId, UUID.randomUUID()));

        assertThatThrownBy(() -> accountService.update(accountId,
                new AccountPatchRequest(name, null, null, null, null, null, null)))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("Account name must not be blank");
        verify(accountRepository, never()).updateColumns(any(), any(), any());
    }

    @Test
    void updateThrowsWhenAccountNotFound() {
        UUID userId = UUID.randomUUID();
        UUID accountId = UUID.randomUUID();
        given(authFacade.currentUser()).willReturn(new CurrentUser(userId, "user@example.com"));
        given(accountRepository.findByIdAndUserIdForUpdate(accountId, userId)).willReturn(Optional.empty());

        assertThatThrownBy(() -> accountService.update(accountId, EMPTY_PATCH))
                .isInstanceOf(NotFoundException.class)
                .hasMessageContaining("Account not found");

        verifyNoMoreInteractions(accountRepository);
    }

    @Test
    void updateThrowsWhenAccountDeletedBeforeTheWrite() {
        UUID accountId = UUID.randomUUID();
        UUID userId = givenExisting(checking(accountId, UUID.randomUUID()));
        given(accountRepository.updateColumns(eq(accountId), eq(userId), any())).willReturn(0);

        assertThatThrownBy(() -> accountService.update(accountId,
                new AccountPatchRequest("Main", null, null, null, null, null, null)))
                .isInstanceOf(NotFoundException.class)
                .hasMessageContaining("Account not found");
    }

    @Test
    void deleteDeletesScopedToCurrentUser() {
        UUID userId = UUID.randomUUID();
        UUID accountId = UUID.randomUUID();
        given(authFacade.currentUser()).willReturn(new CurrentUser(userId, "user@example.com"));
        given(accountRepository.deleteByIdAndUserId(accountId, userId)).willReturn(1);

        accountService.delete(accountId);

        verify(accountRepository).deleteByIdAndUserId(eq(accountId), eq(userId));
        verifyNoMoreInteractions(accountRepository);
    }

    @Test
    void deleteIsNoOpWhenAccountNotFoundForUser() {
        UUID userId = UUID.randomUUID();
        UUID accountId = UUID.randomUUID();
        given(authFacade.currentUser()).willReturn(new CurrentUser(userId, "user@example.com"));
        given(accountRepository.deleteByIdAndUserId(accountId, userId)).willReturn(0);

        accountService.delete(accountId);

        verify(accountRepository).deleteByIdAndUserId(eq(accountId), eq(userId));
        verifyNoMoreInteractions(accountRepository);
    }

    @Test
    void createThrowsConflictWhenNameAndTypeTaken() {
        UUID userId = UUID.randomUUID();
        given(authFacade.currentUser()).willReturn(new CurrentUser(userId, "user@example.com"));
        willThrow(new DuplicateKeyException("dup")).given(accountRepository).save(any(Account.class));

        assertThatThrownBy(() -> accountService.create(
                new AccountRequest("Main", AccountType.CHECKING, "USD", null, null, null, null)))
                .isInstanceOf(ConflictException.class)
                .hasMessage("Account with this name and type already exists")
                .hasCauseInstanceOf(DuplicateKeyException.class);
    }

    @Test
    void updateThrowsConflictWhenNameAndTypeTaken() {
        UUID accountId = UUID.randomUUID();
        UUID userId = givenExisting(checking(accountId, UUID.randomUUID()));
        willThrow(new DuplicateKeyException("dup")).given(accountRepository)
                .updateColumns(eq(accountId), eq(userId), any());

        assertThatThrownBy(() -> accountService.update(accountId,
                new AccountPatchRequest("Main", null, null, null, null, null, null)))
                .isInstanceOf(ConflictException.class)
                .hasMessage("Account with this name and type already exists");
    }

    @Test
    void createCreditAccountPersistsPaymentAndClosingDays() {
        UUID userId = UUID.randomUUID();
        given(authFacade.currentUser()).willReturn(new CurrentUser(userId, "user@example.com"));

        AccountRequest request = new AccountRequest(
                "Visa",
                AccountType.CREDIT,
                "USD",
                new BigDecimal("5000.00"),
                BigDecimal.ZERO,
                10,
                5);

        AccountResponse response = accountService.create(request);

        assertThat(response.type()).isEqualTo(AccountType.CREDIT);
        assertThat(response.paymentDueDay()).isEqualTo(10);
        assertThat(response.closingDay()).isEqualTo(5);
        verify(accountRepository).save(any(Account.class));
    }

    @Test
    void createThrowsWhenCreditMissingClosingDay() {
        UUID userId = UUID.randomUUID();
        given(authFacade.currentUser()).willReturn(new CurrentUser(userId, "user@example.com"));

        AccountRequest request = new AccountRequest(
                "Visa",
                AccountType.CREDIT,
                "USD",
                new BigDecimal("5000.00"),
                null,
                15,
                null);

        assertThatThrownBy(() -> accountService.create(request))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("CREDIT accounts require");

        verifyNoMoreInteractions(accountRepository);
    }

    @ParameterizedTest
    @CsvSource({"1, 31", "31, 1"})
    void createCreditAccountAcceptsBoundaryDays(int paymentDueDay, int closingDay) {
        given(authFacade.currentUser()).willReturn(new CurrentUser(UUID.randomUUID(), "user@example.com"));

        AccountResponse response = accountService.create(creditRequest(paymentDueDay, closingDay));

        assertThat(response.paymentDueDay()).isEqualTo(paymentDueDay);
        assertThat(response.closingDay()).isEqualTo(closingDay);
        verify(accountRepository).save(any(Account.class));
    }

    @ParameterizedTest
    @CsvSource({"0, 5", "32, 5", "10, 0", "10, 32"})
    void createThrowsWhenCreditDayOutOfRange(int paymentDueDay, int closingDay) {
        given(authFacade.currentUser()).willReturn(new CurrentUser(UUID.randomUUID(), "user@example.com"));

        assertThatThrownBy(() -> accountService.create(creditRequest(paymentDueDay, closingDay)))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("paymentDueDay and closingDay must be between 1 and 31");

        verifyNoMoreInteractions(accountRepository);
    }

    @Test
    void createThrowsWhenCreditMissingPaymentDueDay() {
        given(authFacade.currentUser()).willReturn(new CurrentUser(UUID.randomUUID(), "user@example.com"));

        assertThatThrownBy(() -> accountService.create(creditRequest(null, 5)))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("CREDIT accounts require");

        verifyNoMoreInteractions(accountRepository);
    }

    private static AccountRequest creditRequest(Integer paymentDueDay, Integer closingDay) {
        return new AccountRequest(
                "Visa", AccountType.CREDIT, "USD", new BigDecimal("5000.00"), null, paymentDueDay, closingDay);
    }

    // --- statements (ZEN-063); the clock is fixed at 2026-12-07 ---

    private static PaidStatement paidStatement(UUID accountId, LocalDate closingDate, String balance, String paid) {
        return new PaidStatement(Statement.builder()
                .id(UUID.randomUUID())
                .accountId(accountId)
                .closingDate(closingDate)
                .dueDate(closingDate.plusDays(25))
                .balance(new BigDecimal(balance))
                .build(), new BigDecimal(paid));
    }

    /** Stubs the current user, the read of a credit card and its pending total; returns the user id. */
    private UUID givenCard(UUID accountId) {
        UUID userId = UUID.randomUUID();
        given(authFacade.currentUser()).willReturn(new CurrentUser(userId, "user@example.com"));
        given(accountRepository.findByIdAndUserId(accountId, userId))
                .willReturn(Optional.of(credit(accountId, userId)));
        given(transactionRepository.sumPendingByUserIdAndAccountId(userId, accountId)).willReturn(BigDecimal.ZERO);
        return userId;
    }

    @Test
    void getCreditCardAddsLatestStatementWithRemaining() {
        UUID accountId = UUID.randomUUID();
        UUID userId = givenCard(accountId);
        // Closing day 5: the latest closed period ended on 2026-12-05.
        given(statementRepository.findLatestByUserIdAndAccountId(userId, accountId))
                .willReturn(Optional.of(paidStatement(accountId, LocalDate.of(2026, 12, 5), "450.00", "100.00")));

        AccountResponse response = accountService.get(accountId);

        assertThat(response.statementBalance()).isEqualByComparingTo("450.00");
        assertThat(response.lastStatement().remaining()).isEqualByComparingTo("350.00");
        assertThat(response.lastStatement().status()).isEqualTo(StatementStatus.PARTIAL);
        assertThat(response.statementMissing()).isFalse();
    }

    @Test
    void getCreditCardFlagsMissingStatementWhenLatestIsOlderThanLastClosing() {
        UUID accountId = UUID.randomUUID();
        UUID userId = givenCard(accountId);
        given(statementRepository.findLatestByUserIdAndAccountId(userId, accountId))
                .willReturn(Optional.of(paidStatement(accountId, LocalDate.of(2026, 11, 5), "80.00", "0")));

        AccountResponse response = accountService.get(accountId);

        assertThat(response.statementMissing()).isTrue();
        assertThat(response.lastStatement().closingDate()).isEqualTo(LocalDate.of(2026, 11, 5));
    }

    @Test
    void getCreditCardCountsAStatementClosedAFewDaysEarly() {
        UUID accountId = UUID.randomUUID();
        UUID userId = givenCard(accountId);
        // Closing day 5: expected 2026-12-05; the bank closed on the 3rd.
        given(statementRepository.findLatestByUserIdAndAccountId(userId, accountId))
                .willReturn(Optional.of(paidStatement(accountId, LocalDate.of(2026, 12, 3), "80.00", "0")));

        assertThat(accountService.get(accountId).statementMissing()).isFalse();
    }

    @Test
    void getCreditCardWithoutStatementsIsMissingOne() {
        UUID accountId = UUID.randomUUID();
        UUID userId = givenCard(accountId);
        given(statementRepository.findLatestByUserIdAndAccountId(userId, accountId)).willReturn(Optional.empty());

        AccountResponse response = accountService.get(accountId);

        assertThat(response.lastStatement()).isNull();
        assertThat(response.statementBalance()).isEqualByComparingTo(BigDecimal.ZERO);
        assertThat(response.statementMissing()).isTrue();
    }

    @Test
    void getNonCreditAccountDoesNotReadStatements() {
        UUID userId = UUID.randomUUID();
        UUID accountId = UUID.randomUUID();
        given(authFacade.currentUser()).willReturn(new CurrentUser(userId, "user@example.com"));
        given(accountRepository.findByIdAndUserId(accountId, userId))
                .willReturn(Optional.of(checking(accountId, userId)));

        AccountResponse response = accountService.get(accountId);

        assertThat(response.lastStatement()).isNull();
        assertThat(response.statementMissing()).isFalse();
        verifyNoInteractions(statementRepository);
    }

    @Test
    void listAddsLatestStatementToCreditCardsOnly() {
        UUID userId = UUID.randomUUID();
        given(authFacade.currentUser()).willReturn(new CurrentUser(userId, "user@example.com"));
        Account card = credit(UUID.randomUUID(), userId);
        Account cash = account(userId, "Cash");
        given(accountRepository.findByUserIdOrderByCreatedDesc(userId)).willReturn(List.of(card, cash));
        // A statement left from when "Cash" was a credit card is not shown.
        given(statementRepository.findLatestByUserId(userId)).willReturn(Map.of(
                card.getId(), paidStatement(card.getId(), LocalDate.of(2026, 12, 5), "60.00", "60.00"),
                cash.getId(), paidStatement(cash.getId(), LocalDate.of(2026, 12, 5), "70.00", "0")));

        List<AccountResponse> result = accountService.list();

        assertThat(result.get(0).lastStatement().status()).isEqualTo(StatementStatus.PAID);
        assertThat(result.get(0).statementBalance()).isEqualByComparingTo("60.00");
        assertThat(result.get(0).statementMissing()).isFalse();
        assertThat(result.get(1).lastStatement()).isNull();
        assertThat(result.get(1).statementBalance()).isEqualByComparingTo(BigDecimal.ZERO);
        assertThat(result.get(1).statementMissing()).isFalse();
    }

    @Test
    void createCreditCardIsMissingAStatement() {
        given(authFacade.currentUser()).willReturn(new CurrentUser(UUID.randomUUID(), "user@example.com"));

        AccountResponse response = accountService.create(creditRequest(10, 5));

        assertThat(response.lastStatement()).isNull();
        assertThat(response.statementMissing()).isTrue();
    }

    private static final LocalDate LOAN_START = LocalDate.of(2024, 3, 16);

    private static AccountRequest loanRequest(String amount, LocalDate start) {
        return new AccountRequest("Car", AccountType.LOAN, "USD", new BigDecimal("1.00"), new BigDecimal("99.00"),
                16, 5, amount == null ? null : new BigDecimal(amount), start, new BigDecimal("545.86"));
    }

    private Account loan(UUID accountId, UUID userId) {
        return checking(accountId, userId).toBuilder()
                .type(AccountType.LOAN)
                .currentBalance(new BigDecimal("-3929.93"))
                .paymentDueDay(16)
                .loanAmount(new BigDecimal("32159.30"))
                .loanStartDate(LOAN_START)
                .build();
    }

    private static AccountPatchRequest loanPatch(String balance, String loanAmount, String monthlyPayment) {
        return new AccountPatchRequest(null, null, null, null, balance == null ? null : new BigDecimal(balance), null,
                null, loanAmount == null ? null : new BigDecimal(loanAmount), null,
                monthlyPayment == null ? null : new BigDecimal(monthlyPayment));
    }

    @Test
    void createLoanStartsAtMinusLoanAmountAndKeepsOnlyLoanFields() {
        given(authFacade.currentUser()).willReturn(new CurrentUser(UUID.randomUUID(), "user@example.com"));

        AccountResponse response = accountService.create(loanRequest("32159.30", LOAN_START));

        assertThat(response.currentBalance()).isEqualByComparingTo("-32159.30");
        assertThat(response.loanAmount()).isEqualByComparingTo("32159.30");
        assertThat(response.loanStartDate()).isEqualTo(LOAN_START);
        assertThat(response.monthlyPayment()).isEqualByComparingTo("545.86");
        assertThat(response.paymentDueDay()).isEqualTo(16);
        assertThat(response.closingDay()).isNull();
        assertThat(response.creditLimit()).isNull();
        assertThat(response.loanPrincipalPaid()).isEqualByComparingTo("0");
        assertThat(response.loanInterestPaid()).isEqualByComparingTo("0");
        ArgumentCaptor<Account> saved = ArgumentCaptor.forClass(Account.class);
        verify(accountRepository).save(saved.capture());
        assertThat(saved.getValue().getCurrentBalance()).isEqualByComparingTo("-32159.30");
        assertThat(saved.getValue().getLoanStartDate()).isEqualTo(LOAN_START);
    }

    @Test
    void createLoanWithoutDueDayOrMonthlyPayment() {
        given(authFacade.currentUser()).willReturn(new CurrentUser(UUID.randomUUID(), "user@example.com"));

        AccountResponse response = accountService.create(new AccountRequest("Car", AccountType.LOAN, "USD", null,
                null, null, null, new BigDecimal("100.00"), LOAN_START, null));

        assertThat(response.paymentDueDay()).isNull();
        assertThat(response.monthlyPayment()).isNull();
    }

    @ParameterizedTest
    @CsvSource(value = {"NULL, 2024-03-16", "100.00, NULL"}, nullValues = "NULL")
    void createLoanRequiresAmountAndStartDate(String amount, LocalDate start) {
        given(authFacade.currentUser()).willReturn(new CurrentUser(UUID.randomUUID(), "user@example.com"));

        assertThatThrownBy(() -> accountService.create(loanRequest(amount, start)))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("LOAN accounts require loanAmount and loanStartDate");
        verify(accountRepository, never()).save(any());
    }

    @ParameterizedTest
    @ValueSource(ints = {0, 32})
    void createLoanRejectsDueDayOutOfRange(int day) {
        given(authFacade.currentUser()).willReturn(new CurrentUser(UUID.randomUUID(), "user@example.com"));

        assertThatThrownBy(() -> accountService.create(new AccountRequest("Car", AccountType.LOAN, "USD", null, null,
                day, null, new BigDecimal("100.00"), LOAN_START, null)))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("paymentDueDay must be between 1 and 31");
    }

    @Test
    void createOtherTypeDropsLoanFields() {
        given(authFacade.currentUser()).willReturn(new CurrentUser(UUID.randomUUID(), "user@example.com"));

        AccountResponse response = accountService.create(new AccountRequest("Main", AccountType.CHECKING, "USD", null,
                new BigDecimal("5.00"), null, null, new BigDecimal("100.00"), LOAN_START, new BigDecimal("1.00")));

        assertThat(response.currentBalance()).isEqualByComparingTo("5.00");
        assertThat(response.loanAmount()).isNull();
        assertThat(response.loanStartDate()).isNull();
        assertThat(response.monthlyPayment()).isNull();
        assertThat(response.loanPrincipalPaid()).isNull();
        assertThat(response.loanInterestPaid()).isNull();
    }

    @ParameterizedTest
    @CsvSource({"CHECKING, LOAN", "LOAN, CREDIT"})
    void updateCannotChangeTypeToOrFromLoan(AccountType from, AccountType to) {
        UUID accountId = UUID.randomUUID();
        Account existing = from == AccountType.LOAN
                ? loan(accountId, UUID.randomUUID()) : checking(accountId, UUID.randomUUID());
        givenExisting(existing);

        assertThatThrownBy(() -> accountService.update(accountId,
                new AccountPatchRequest(null, to, null, null, null, 10, 5)))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("An account cannot be changed to or from a loan; create a new account instead");
        verify(accountRepository, never()).updateColumns(any(), any(), any());
    }

    @Test
    void updateLoanIgnoresACreditLimit() {
        UUID accountId = UUID.randomUUID();
        UUID userId = givenExisting(loan(accountId, UUID.randomUUID()));
        given(transactionRepository.sumPendingByUserIdAndAccountId(userId, accountId)).willReturn(BigDecimal.ZERO);
        given(loanPaymentRepository.postedTotals(userId, accountId)).willReturn(LoanTotals.NONE);

        AccountResponse response = accountService.update(accountId,
                new AccountPatchRequest(null, null, null, new BigDecimal("5000.00"), null, null, null));

        assertThat(response.creditLimit()).isNull();
        verify(accountRepository, never()).updateColumns(any(), any(), any());
    }

    @Test
    void updateLoanAmountMovesBalanceByTheDifference() {
        UUID accountId = UUID.randomUUID();
        UUID userId = givenExisting(loan(accountId, UUID.randomUUID()));
        given(loanPaymentRepository.sumPrincipal(userId, accountId, null)).willReturn(new BigDecimal("28229.37"));
        given(accountRepository.updateColumns(eq(accountId), eq(userId), any())).willReturn(1);
        given(loanPaymentRepository.postedTotals(userId, accountId))
                .willReturn(new LoanTotals(new BigDecimal("28229.37"), new BigDecimal("2746.42")));

        AccountResponse response = accountService.update(accountId, loanPatch(null, "32000.00", "600.00"));

        assertThat(capturedChanges(accountId, userId)).containsOnly(
                entry(AccountColumn.CURRENT_BALANCE, new BigDecimal("-3770.63")),
                entry(AccountColumn.LOAN_AMOUNT, new BigDecimal("32000.00")),
                entry(AccountColumn.MONTHLY_PAYMENT, new BigDecimal("600.00")));
        assertThat(response.currentBalance()).isEqualByComparingTo("-3770.63");
        assertThat(response.loanPrincipalPaid()).isEqualByComparingTo("28229.37");
        assertThat(response.loanInterestPaid()).isEqualByComparingTo("2746.42");
    }

    @Test
    void updateLoanAmountKeepsAGivenBalance() {
        UUID accountId = UUID.randomUUID();
        UUID userId = givenExisting(loan(accountId, UUID.randomUUID()));
        given(accountRepository.updateColumns(eq(accountId), eq(userId), any())).willReturn(1);
        given(loanPaymentRepository.postedTotals(userId, accountId)).willReturn(LoanTotals.NONE);

        accountService.update(accountId, loanPatch("-100.00", "40000.00", null));

        assertThat(capturedChanges(accountId, userId)).containsOnly(
                entry(AccountColumn.CURRENT_BALANCE, new BigDecimal("-100.00")),
                entry(AccountColumn.LOAN_AMOUNT, new BigDecimal("40000.00")));
    }

    @Test
    void updateLoanAmountCannotGoBelowThePrincipalPaid() {
        UUID accountId = UUID.randomUUID();
        UUID userId = givenExisting(loan(accountId, UUID.randomUUID()));
        given(loanPaymentRepository.sumPrincipal(userId, accountId, null)).willReturn(new BigDecimal("28229.37"));

        assertThatThrownBy(() -> accountService.update(accountId, loanPatch(null, "28229.36", null)))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("Loan amount cannot be less than the principal already paid (28229.37)");
        verify(accountRepository, never()).updateColumns(any(), any(), any());
    }

    @Test
    void updateLoanAmountDownToThePrincipalPaid() {
        UUID accountId = UUID.randomUUID();
        UUID userId = givenExisting(loan(accountId, UUID.randomUUID()));
        given(loanPaymentRepository.sumPrincipal(userId, accountId, null)).willReturn(new BigDecimal("28229.37"));
        given(accountRepository.updateColumns(eq(accountId), eq(userId), any())).willReturn(1);
        given(loanPaymentRepository.postedTotals(userId, accountId)).willReturn(LoanTotals.NONE);

        AccountResponse response = accountService.update(accountId, loanPatch(null, "28229.37", null));

        assertThat(response.loanAmount()).isEqualByComparingTo("28229.37");
        assertThat(response.currentBalance()).isEqualByComparingTo("0.00");
    }

    private static AccountPatchRequest startPatch(LocalDate start) {
        return new AccountPatchRequest(null, null, null, null, null, null, null, null, start, null);
    }

    @Test
    void updateLoanStartDateCannotMovePastTheFirstPayment() {
        UUID accountId = UUID.randomUUID();
        UUID userId = givenExisting(loan(accountId, UUID.randomUUID()));
        given(loanPaymentRepository.findFirstPaymentDate(userId, accountId))
                .willReturn(Optional.of(LocalDate.of(2024, 4, 1)));

        assertThatThrownBy(() -> accountService.update(accountId, startPatch(LocalDate.of(2024, 4, 2))))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("Loan start date cannot be after the first payment (2024-04-01)");
        verify(accountRepository, never()).updateColumns(any(), any(), any());
    }

    @ParameterizedTest
    @ValueSource(strings = {"2024-04-01", "2024-03-20"})
    void updateLoanStartDateUpToTheFirstPayment(String start) {
        UUID accountId = UUID.randomUUID();
        UUID userId = givenExisting(loan(accountId, UUID.randomUUID()));
        given(loanPaymentRepository.findFirstPaymentDate(userId, accountId))
                .willReturn(Optional.of(LocalDate.of(2024, 4, 1)));
        given(accountRepository.updateColumns(eq(accountId), eq(userId), any())).willReturn(1);
        given(loanPaymentRepository.postedTotals(userId, accountId)).willReturn(LoanTotals.NONE);

        accountService.update(accountId, startPatch(LocalDate.parse(start)));

        assertThat(capturedChanges(accountId, userId)).containsOnly(
                entry(AccountColumn.LOAN_START_DATE, LocalDate.parse(start)));
    }

    @Test
    void updateLoanStartDateOfALoanWithoutPayments() {
        UUID accountId = UUID.randomUUID();
        UUID userId = givenExisting(loan(accountId, UUID.randomUUID()));
        given(loanPaymentRepository.findFirstPaymentDate(userId, accountId)).willReturn(Optional.empty());
        given(accountRepository.updateColumns(eq(accountId), eq(userId), any())).willReturn(1);
        given(loanPaymentRepository.postedTotals(userId, accountId)).willReturn(LoanTotals.NONE);

        AccountResponse response = accountService.update(accountId, startPatch(LocalDate.of(2025, 1, 1)));

        assertThat(response.loanStartDate()).isEqualTo(LocalDate.of(2025, 1, 1));
    }

    @Test
    void updateLoanStartDateEarlierDoesNotReadPayments() {
        UUID accountId = UUID.randomUUID();
        UUID userId = givenExisting(loan(accountId, UUID.randomUUID()));
        given(accountRepository.updateColumns(eq(accountId), eq(userId), any())).willReturn(1);
        given(loanPaymentRepository.postedTotals(userId, accountId)).willReturn(LoanTotals.NONE);

        accountService.update(accountId, startPatch(LOAN_START.minusDays(1)));

        verify(loanPaymentRepository, never()).findFirstPaymentDate(any(), any());
    }

    @Test
    void listAddsLoanTotalsToLoansOnly() {
        UUID userId = UUID.randomUUID();
        given(authFacade.currentUser()).willReturn(new CurrentUser(userId, "user@example.com"));
        Account car = loan(UUID.randomUUID(), userId);
        Account newLoan = loan(UUID.randomUUID(), userId);
        Account cash = account(userId, "Cash");
        given(accountRepository.findByUserIdOrderByCreatedDesc(userId)).willReturn(List.of(car, newLoan, cash));
        given(loanPaymentRepository.postedTotalsByAccount(userId)).willReturn(Map.of(
                car.getId(), new LoanTotals(new BigDecimal("450.71"), new BigDecimal("95.15")),
                cash.getId(), new LoanTotals(BigDecimal.ONE, BigDecimal.ONE)));

        List<AccountResponse> result = accountService.list();

        assertThat(result.get(0).loanPrincipalPaid()).isEqualByComparingTo("450.71");
        assertThat(result.get(0).loanInterestPaid()).isEqualByComparingTo("95.15");
        assertThat(result.get(1).loanPrincipalPaid()).isEqualByComparingTo("0");
        assertThat(result.get(2).loanPrincipalPaid()).isNull();
    }

    @Test
    void getOfANonLoanDoesNotReadLoanTotals() {
        UUID userId = UUID.randomUUID();
        given(authFacade.currentUser()).willReturn(new CurrentUser(userId, "user@example.com"));
        Account cash = account(userId, "Cash");
        given(accountRepository.findByIdAndUserId(cash.getId(), userId)).willReturn(Optional.of(cash));

        assertThat(accountService.get(cash.getId()).loanPrincipalPaid()).isNull();
        verifyNoInteractions(loanPaymentRepository);
    }
}
