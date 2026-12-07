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
import com.github.aliandr13.zenmo.transaction.TransactionRepository;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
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
import static org.mockito.Mockito.verifyNoMoreInteractions;

@ExtendWith(MockitoExtension.class)
class AccountServiceTest {

    @Mock
    private AccountRepository accountRepository;

    @Mock
    private TransactionRepository transactionRepository;

    @Mock
    private AuthFacade authFacade;

    @InjectMocks
    private AccountService accountService;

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
                .statementBalance(BigDecimal.ZERO)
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
                .statementBalance(BigDecimal.ZERO)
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
                .statementBalance(BigDecimal.ZERO)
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
                new AccountRequest("  Main ", AccountType.CHECKING, "USD", null, null, null, null, null);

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
                new BigDecimal("20.50"),
                null,
                null);

        AccountResponse response = accountService.create(request);

        assertThat(response.currentBalance()).isEqualByComparingTo("10.00");
        assertThat(response.statementBalance()).isEqualByComparingTo("20.50");
        verify(accountRepository).save(any(Account.class));
    }

    private static final AccountPatchRequest EMPTY_PATCH =
            new AccountPatchRequest(null, null, null, null, null, null, null, null);

    private Account checking(UUID accountId, UUID userId) {
        return Account.builder()
                .id(accountId)
                .userId(userId)
                .name("Old")
                .type(AccountType.CHECKING)
                .currency("USD")
                .currentBalance(new BigDecimal("50.00"))
                .statementBalance(new BigDecimal("40.00"))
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
                new AccountPatchRequest(" New  ", AccountType.SAVINGS, "EUR", null, null, null, null, null));

        assertThat(capturedChanges(accountId, userId)).containsExactly(
                entry(AccountColumn.NAME, "New"),
                entry(AccountColumn.TYPE, AccountType.SAVINGS),
                entry(AccountColumn.CURRENCY, "EUR"));
        assertThat(response.name()).isEqualTo("New");
        assertThat(response.type()).isEqualTo(AccountType.SAVINGS);
        assertThat(response.currency()).isEqualTo("EUR");
        assertThat(response.currentBalance()).isEqualByComparingTo("50.00");
        assertThat(response.statementBalance()).isEqualByComparingTo("40.00");
        assertThat(response.pendingTotal()).isEqualByComparingTo("-7.00");
        assertThat(response.createdAt()).isEqualTo(Instant.parse("2024-01-01T00:00:00Z"));
    }

    @Test
    void updateAppliesBalancesWhenProvided() {
        UUID accountId = UUID.randomUUID();
        UUID userId = givenExisting(checking(accountId, UUID.randomUUID()));
        given(accountRepository.updateColumns(eq(accountId), eq(userId), any())).willReturn(1);

        accountService.update(accountId, new AccountPatchRequest(
                null, null, null, null, new BigDecimal("12.34"), new BigDecimal("0"), null, null));

        assertThat(capturedChanges(accountId, userId)).containsOnlyKeys(
                AccountColumn.CURRENT_BALANCE, AccountColumn.STATEMENT_BALANCE);
    }

    @Test
    void updateWithoutChangesWritesNothing() {
        UUID accountId = UUID.randomUUID();
        UUID userId = givenExisting(checking(accountId, UUID.randomUUID()));
        given(transactionRepository.sumPendingByUserIdAndAccountId(userId, accountId)).willReturn(BigDecimal.ZERO);

        // Same values as stored: amounts with another scale and a name with spaces around it are not changes.
        AccountResponse response = accountService.update(accountId, new AccountPatchRequest(
                " Old ", AccountType.CHECKING, "USD", null, new BigDecimal("50"), new BigDecimal("40.000"), null,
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

        accountService.update(accountId, new AccountPatchRequest("OLD", null, null, null, null, null, null, null));

        assertThat(capturedChanges(accountId, userId)).containsExactly(entry(AccountColumn.NAME, "OLD"));
    }

    @Test
    void updateOfOneCreditDayKeepsTheOther() {
        UUID accountId = UUID.randomUUID();
        UUID userId = givenExisting(credit(accountId, UUID.randomUUID()));
        given(accountRepository.updateColumns(eq(accountId), eq(userId), any())).willReturn(1);

        AccountResponse response = accountService.update(accountId,
                new AccountPatchRequest(null, null, null, null, null, null, null, 20));

        assertThat(capturedChanges(accountId, userId)).containsExactly(entry(AccountColumn.CLOSING_DAY, 20));
        assertThat(response.paymentDueDay()).isEqualTo(10);
        assertThat(response.creditLimit()).isEqualByComparingTo("1000.00");
    }

    @Test
    void updateToCreditNeedsBothDays() {
        UUID accountId = UUID.randomUUID();
        givenExisting(checking(accountId, UUID.randomUUID()));

        assertThatThrownBy(() -> accountService.update(accountId,
                new AccountPatchRequest(null, AccountType.CREDIT, null, null, null, null, 10, null)))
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
                null, AccountType.CREDIT, null, new BigDecimal("500"), null, null, 1, 31));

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
                new AccountPatchRequest(null, AccountType.CHECKING, null, null, null, null, null, null));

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
                new AccountPatchRequest(name, null, null, null, null, null, null, null)))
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
                new AccountPatchRequest("Main", null, null, null, null, null, null, null)))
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
                new AccountRequest("Main", AccountType.CHECKING, "USD", null, null, null, null, null)))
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
                new AccountPatchRequest("Main", null, null, null, null, null, null, null)))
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
                new BigDecimal("-100.00"),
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
                "Visa", AccountType.CREDIT, "USD", new BigDecimal("5000.00"), null, null, paymentDueDay, closingDay);
    }
}
