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
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.DuplicateKeyException;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.willThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

@ExtendWith(MockitoExtension.class)
class StatementServiceTest {

    /** The fixed "today" of the service's clock. */
    private static final LocalDate TODAY = LocalDate.of(2026, 12, 7);
    private static final LocalDate CLOSING = LocalDate.of(2026, 11, 28);
    private static final LocalDate DUE = LocalDate.of(2026, 12, 22);

    @Mock
    private StatementRepository statementRepository;

    @Mock
    private AccountRepository accountRepository;

    @Mock
    private TransactionRepository transactionRepository;

    @Mock
    private AuthFacade authFacade;

    private StatementService service;

    private final UUID userId = UUID.randomUUID();
    private final UUID accountId = UUID.randomUUID();

    @BeforeEach
    void setUp() {
        service = new StatementService(statementRepository, accountRepository, transactionRepository, authFacade,
                Clock.fixed(Instant.parse("2026-12-07T12:00:00Z"), ZoneOffset.UTC));
        given(authFacade.currentUser()).willReturn(new CurrentUser(userId, "user@example.com"));
    }

    private Account account(AccountType type) {
        boolean credit = type == AccountType.CREDIT;
        return Account.builder()
                .id(accountId)
                .userId(userId)
                .name("Visa")
                .type(type)
                .currency("USD")
                .currentBalance(new BigDecimal("-300.00"))
                .paymentDueDay(credit ? 22 : null)
                .closingDay(credit ? 28 : null)
                .createdAt(Instant.now())
                .build();
    }

    private void givenAccount(AccountType type) {
        given(accountRepository.findByIdAndUserId(accountId, userId)).willReturn(Optional.of(account(type)));
    }

    private PaidStatement stored(UUID id, String balance, String paid) {
        return new PaidStatement(Statement.builder()
                .id(id)
                .userId(userId)
                .accountId(accountId)
                .closingDate(CLOSING)
                .dueDate(DUE)
                .balance(new BigDecimal(balance))
                .build(), new BigDecimal(paid));
    }

    private static StatementRequest request(LocalDate closing, LocalDate due, String balance) {
        return new StatementRequest(closing, due, new BigDecimal(balance));
    }

    @Test
    void listReturnsStatementsWithStatus() {
        givenAccount(AccountType.CREDIT);
        given(statementRepository.findByUserIdAndAccountId(userId, accountId))
                .willReturn(List.of(stored(UUID.randomUUID(), "450.00", "450.00"),
                        stored(UUID.randomUUID(), "200.00", "50.00")));

        List<StatementResponse> result = service.list(accountId);

        assertThat(result).extracting(StatementResponse::status)
                .containsExactly(StatementStatus.PAID, StatementStatus.PARTIAL);
        assertThat(result.get(1).remaining()).isEqualByComparingTo("150.00");
    }

    @Test
    void listThrowsWhenAccountIsNotTheUsers() {
        given(accountRepository.findByIdAndUserId(accountId, userId)).willReturn(Optional.empty());

        assertThatThrownBy(() -> service.list(accountId))
                .isInstanceOf(NotFoundException.class)
                .hasMessage("Account not found");
        verify(statementRepository, never()).findByUserIdAndAccountId(any(), any());
    }

    @Test
    void suggestUsesLastClosingDateAndBalanceAtClosing() {
        givenAccount(AccountType.CREDIT);
        // Current balance -300.00; -50.00 of it was posted after the closing date (a purchase), so the card owed
        // 250.00 at closing.
        given(transactionRepository.sumPostedAfterByUserIdAndAccountId(userId, accountId, CLOSING))
                .willReturn(new BigDecimal("-50.00"));

        StatementSuggestion s = service.suggest(accountId, null);

        assertThat(s.closingDate()).isEqualTo(CLOSING);
        assertThat(s.dueDate()).isEqualTo(DUE);
        assertThat(s.balance()).isEqualByComparingTo("250.00");
    }

    @Test
    void suggestUsesTheGivenClosingDate() {
        givenAccount(AccountType.CREDIT);
        LocalDate october = LocalDate.of(2026, 10, 28);
        given(transactionRepository.sumPostedAfterByUserIdAndAccountId(userId, accountId, october))
                .willReturn(new BigDecimal("100.00"));

        StatementSuggestion s = service.suggest(accountId, october);

        assertThat(s.closingDate()).isEqualTo(october);
        assertThat(s.dueDate()).isEqualTo(LocalDate.of(2026, 11, 22));
        assertThat(s.balance()).isEqualByComparingTo("400.00");
    }

    @Test
    void suggestAcceptsTodayAsClosingDate() {
        givenAccount(AccountType.CREDIT);
        given(transactionRepository.sumPostedAfterByUserIdAndAccountId(userId, accountId, TODAY))
                .willReturn(BigDecimal.ZERO);

        assertThat(service.suggest(accountId, TODAY).closingDate()).isEqualTo(TODAY);
    }

    @Test
    void suggestRejectsClosingDateInTheFuture() {
        givenAccount(AccountType.CREDIT);

        assertThatThrownBy(() -> service.suggest(accountId, TODAY.plusDays(1)))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("closingDate must not be in the future");
        verifyNoInteractions(transactionRepository);
    }

    @Test
    void suggestRejectsNonCreditAccount() {
        givenAccount(AccountType.CHECKING);

        assertThatThrownBy(() -> service.suggest(accountId, null))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("Only credit accounts have statements");
    }

    @Test
    void createSavesStatementAndReturnsItWithPaidCredits() {
        givenAccount(AccountType.CREDIT);
        given(statementRepository.findByIdAndUserIdAndAccountId(any(), any(), any()))
                .willAnswer(inv -> Optional.of(stored(inv.getArgument(0), "450.00", "0")));

        StatementResponse response = service.create(accountId, request(CLOSING, DUE, "450.00"));

        ArgumentCaptor<Statement> captor = ArgumentCaptor.forClass(Statement.class);
        verify(statementRepository).save(captor.capture());
        Statement saved = captor.getValue();
        assertThat(saved.getUserId()).isEqualTo(userId);
        assertThat(saved.getAccountId()).isEqualTo(accountId);
        assertThat(saved.getClosingDate()).isEqualTo(CLOSING);
        assertThat(saved.getDueDate()).isEqualTo(DUE);
        assertThat(saved.getBalance()).isEqualByComparingTo("450.00");
        assertThat(saved.getCreatedAt()).isEqualTo(Instant.parse("2026-12-07T12:00:00Z"));
        assertThat(response.id()).isEqualTo(saved.getId());
        assertThat(response.status()).isEqualTo(StatementStatus.DUE);
    }

    @Test
    void createAcceptsClosingTodayAndDueOnClosingDay() {
        givenAccount(AccountType.CREDIT);
        given(statementRepository.findByIdAndUserIdAndAccountId(any(), any(), any()))
                .willAnswer(inv -> Optional.of(stored(inv.getArgument(0), "1.00", "0")));

        service.create(accountId, request(TODAY, TODAY, "1.00"));

        verify(statementRepository).save(any());
    }

    @Test
    void createRejectsFutureClosingDate() {
        givenAccount(AccountType.CREDIT);

        assertThatThrownBy(() -> service.create(accountId, request(TODAY.plusDays(1), TODAY.plusDays(20), "1.00")))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("closingDate must not be in the future");
        verify(statementRepository, never()).save(any());
    }

    @Test
    void createRejectsDueDateBeforeClosingDate() {
        givenAccount(AccountType.CREDIT);

        assertThatThrownBy(() -> service.create(accountId, request(CLOSING, CLOSING.minusDays(1), "1.00")))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("dueDate must not be before closingDate");
        verify(statementRepository, never()).save(any());
    }

    @Test
    void createRejectsNonCreditAccount() {
        givenAccount(AccountType.SAVINGS);

        assertThatThrownBy(() -> service.create(accountId, request(CLOSING, DUE, "1.00")))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("Only credit accounts have statements");
        verify(statementRepository, never()).save(any());
    }

    @Test
    void createThrowsNotFoundForAnotherUsersAccount() {
        given(accountRepository.findByIdAndUserId(accountId, userId)).willReturn(Optional.empty());

        assertThatThrownBy(() -> service.create(accountId, request(CLOSING, DUE, "1.00")))
                .isInstanceOf(NotFoundException.class)
                .hasMessage("Account not found");
    }

    @Test
    void createMapsDuplicateClosingDateToConflict() {
        givenAccount(AccountType.CREDIT);
        willThrow(new DuplicateKeyException("dup")).given(statementRepository).save(any());

        assertThatThrownBy(() -> service.create(accountId, request(CLOSING, DUE, "1.00")))
                .isInstanceOf(ConflictException.class)
                .hasMessage("A statement with this closing date already exists for this account");
    }

    @Test
    void createMapsDeletedAccountToNotFound() {
        givenAccount(AccountType.CREDIT);
        willThrow(new DataIntegrityViolationException("fk")).given(statementRepository).save(any());

        assertThatThrownBy(() -> service.create(accountId, request(CLOSING, DUE, "1.00")))
                .isInstanceOf(NotFoundException.class)
                .hasMessage("Account not found");
    }

    @Test
    void updateWritesFieldsAndReturnsStatement() {
        givenAccount(AccountType.CREDIT);
        UUID id = UUID.randomUUID();
        given(statementRepository.update(any())).willReturn(1);
        given(statementRepository.findByIdAndUserIdAndAccountId(id, userId, accountId))
                .willReturn(Optional.of(stored(id, "500.00", "500.00")));

        StatementResponse response = service.update(accountId, id, request(CLOSING, DUE, "500.00"));

        ArgumentCaptor<Statement> captor = ArgumentCaptor.forClass(Statement.class);
        verify(statementRepository).update(captor.capture());
        assertThat(captor.getValue().getId()).isEqualTo(id);
        assertThat(captor.getValue().getUserId()).isEqualTo(userId);
        assertThat(captor.getValue().getAccountId()).isEqualTo(accountId);
        assertThat(captor.getValue().getBalance()).isEqualByComparingTo("500.00");
        assertThat(response.status()).isEqualTo(StatementStatus.PAID);
    }

    @Test
    void updateThrowsNotFoundWhenNoRowUpdated() {
        givenAccount(AccountType.CREDIT);
        given(statementRepository.update(any())).willReturn(0);

        assertThatThrownBy(() -> service.update(accountId, UUID.randomUUID(), request(CLOSING, DUE, "1.00")))
                .isInstanceOf(NotFoundException.class)
                .hasMessage("Statement not found");
    }

    @Test
    void updateThrowsNotFoundWhenDeletedBeforeReadBack() {
        givenAccount(AccountType.CREDIT);
        given(statementRepository.update(any())).willReturn(1);
        given(statementRepository.findByIdAndUserIdAndAccountId(any(), any(), any())).willReturn(Optional.empty());

        assertThatThrownBy(() -> service.update(accountId, UUID.randomUUID(), request(CLOSING, DUE, "1.00")))
                .isInstanceOf(NotFoundException.class)
                .hasMessage("Statement not found");
    }

    @Test
    void updateMapsDuplicateClosingDateToConflict() {
        givenAccount(AccountType.CREDIT);
        willThrow(new DuplicateKeyException("dup")).given(statementRepository).update(any());

        assertThatThrownBy(() -> service.update(accountId, UUID.randomUUID(), request(CLOSING, DUE, "1.00")))
                .isInstanceOf(ConflictException.class);
    }

    @Test
    void updateRejectsAccountNoLongerCredit() {
        // The card was changed to another type after the statement was entered.
        givenAccount(AccountType.CHECKING);

        assertThatThrownBy(() -> service.update(accountId, UUID.randomUUID(), request(CLOSING, DUE, "1.00")))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("Only credit accounts have statements");
        verify(statementRepository, never()).update(any());
    }

    @Test
    void updateValidatesDates() {
        givenAccount(AccountType.CREDIT);

        assertThatThrownBy(() -> service.update(accountId, UUID.randomUUID(),
                request(CLOSING, CLOSING.minusDays(1), "1.00")))
                .isInstanceOf(IllegalArgumentException.class);
        verify(statementRepository, never()).update(any());
    }

    @Test
    void deleteIsScopedToUserAndAccount() {
        UUID id = UUID.randomUUID();

        service.delete(accountId, id);

        verify(statementRepository).deleteByIdAndUserIdAndAccountId(id, userId, accountId);
    }
}
