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
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.DuplicateKeyException;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.willThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

@ExtendWith(MockitoExtension.class)
class BillServiceTest {

    /** The fixed "now" of the service's clock: today is 2026-12-16. */
    private static final Instant NOW = Instant.parse("2026-12-16T12:00:00.123456789Z");

    /** When {@link #stored} bills were created: after their previous due dates, so they can't be overdue. */
    private static final Instant CREATED = Instant.parse("2026-12-12T00:00:00Z");

    @Mock
    private BillRepository billRepository;

    @Mock
    private AccountRepository accountRepository;

    @Mock
    private AuthFacade authFacade;

    private BillService service;

    private final UUID userId = UUID.randomUUID();
    private final UUID accountId = UUID.randomUUID();

    @BeforeEach
    void setUp() {
        service = new BillService(billRepository, accountRepository, authFacade, Clock.fixed(NOW, ZoneOffset.UTC));
        given(authFacade.currentUser()).willReturn(new CurrentUser(userId, "user@example.com"));
        lenient().when(billRepository.findPaymentsByIdAndUserId(any(), eq(userId), any()))
                .thenReturn(BillPayments.NONE);
    }

    private static BillRequest request(String name, int dueDay, String currency, UUID accountId) {
        return new BillRequest(name, dueDay, new BigDecimal("45.50"), currency, accountId);
    }

    private Bill stored(UUID id, String name, int dueDay) {
        return Bill.builder()
                .id(id)
                .userId(userId)
                .name(name)
                .dueDay(dueDay)
                .expectedAmount(new BigDecimal("45.50"))
                .currency("USD")
                .createdAt(CREATED)
                .trackedSince(CREATED)
                .build();
    }

    private void givenAccount(AccountType type, String currency) {
        givenAccount(type, currency, false);
    }

    private void givenAccount(AccountType type, String currency, boolean archived) {
        given(accountRepository.findByIdAndUserIdForShare(accountId, userId)).willReturn(Optional.of(Account.builder()
                .id(accountId)
                .userId(userId)
                .name("Checking")
                .type(type)
                .currency(currency)
                .currentBalance(BigDecimal.ZERO)
                .archived(archived)
                .build()));
    }

    @Test
    void listReadsAllPaymentsInOneQueryAndComputesThePaidState() {
        UUID phone = UUID.randomUUID();
        UUID rent = UUID.randomUUID();
        UUID water = UUID.randomUUID();
        Bill longAgo = stored(water, "Water", 10).toBuilder().trackedSince(Instant.parse("2026-01-01T00:00:00Z")).build();
        given(billRepository.findByUserIdOrderByName(userId))
                .willReturn(List.of(stored(phone, "Phone", 16), stored(rent, "Rent", 1), longAgo));
        given(billRepository.findPaymentsByUserId(userId, LocalDate.of(2026, 10, 1))).willReturn(Map.of(
                phone, new BillPayments(LocalDate.of(2026, 12, 3), List.of(
                        new BillPayment(LocalDate.of(2026, 12, 3), new BigDecimal("40.00"))))));

        List<BillResponse> bills = service.list();

        BillResponse paid = bills.get(0);
        assertThat(paid.status()).isEqualTo(BillStatus.PAID);
        assertThat(paid.paidThisCycle()).isEqualByComparingTo("40.00");
        assertThat(paid.lastPaidDate()).isEqualTo(LocalDate.of(2026, 12, 3));
        assertThat(paid.nextDueDate()).isEqualTo(LocalDate.of(2027, 1, 16));
        BillResponse due = bills.get(1);
        assertThat(due.status()).isEqualTo(BillStatus.DUE);
        assertThat(due.paidThisCycle()).isEqualByComparingTo("0.00");
        assertThat(due.lastPaidDate()).isNull();
        BillResponse overdue = bills.get(2); // tracked on Dec 10, no payment
        assertThat(overdue.status()).isEqualTo(BillStatus.OVERDUE);
        assertThat(overdue.nextDueDate()).isEqualTo(LocalDate.of(2026, 12, 10));
    }

    @Test
    void listWithoutBillsSkipsThePaymentsQuery() {
        assertThat(service.list()).isEmpty();
        verify(billRepository, never()).findPaymentsByUserId(any(), any());
    }

    @Test
    void trackedFromIsTheDayInTheClockZone() {
        // 2026-12-12T00:00Z is still Dec 11 in Chicago: tracked the day before its Dec 12 due date, so it is overdue.
        UUID id = UUID.randomUUID();
        given(billRepository.findByUserIdOrderByName(userId)).willReturn(List.of(stored(id, "Gym", 12)));
        BillService chicago = new BillService(billRepository, accountRepository, authFacade,
                Clock.fixed(NOW, ZoneId.of("America/Chicago")));

        assertThat(chicago.list().getFirst().status()).isEqualTo(BillStatus.OVERDUE);
        assertThat(service.list().getFirst().status()).isEqualTo(BillStatus.DUE); // UTC: created Dec 12
    }

    @Test
    void createTracksTheBillFromItsCreation() {
        service.create(request("Phone", 5, "USD", null));

        ArgumentCaptor<Bill> saved = ArgumentCaptor.forClass(Bill.class);
        verify(billRepository).save(saved.capture());
        assertThat(saved.getValue().getTrackedSince()).isEqualTo(saved.getValue().getCreatedAt());
    }

    @Test
    void updateKeepsTrackedSince() {
        UUID id = UUID.randomUUID();
        Bill existing = stored(id, "Phone", 5).toBuilder().trackedSince(Instant.parse("2026-12-14T00:00:00Z")).build();
        given(billRepository.findByIdAndUserIdForUpdate(id, userId)).willReturn(Optional.of(existing));
        given(billRepository.update(any())).willReturn(1);

        service.update(id, request("Phone", 5, "USD", null));

        ArgumentCaptor<Bill> saved = ArgumentCaptor.forClass(Bill.class);
        verify(billRepository).update(saved.capture());
        assertThat(saved.getValue().getTrackedSince()).isEqualTo(existing.getTrackedSince());
    }

    @Test
    void newDueDayRestartsTheTracking() {
        UUID id = UUID.randomUUID();
        given(billRepository.findByIdAndUserIdForUpdate(id, userId)).willReturn(Optional.of(stored(id, "Phone", 5)));
        given(billRepository.update(any())).willReturn(1);

        service.update(id, request("Phone", 20, "USD", null));

        ArgumentCaptor<Bill> saved = ArgumentCaptor.forClass(Bill.class);
        verify(billRepository).update(saved.capture());
        assertThat(saved.getValue().getTrackedSince()).isEqualTo(NOW.truncatedTo(ChronoUnit.MICROS));
    }

    @Test
    void currencyCannotChangeWhilePaymentsInTheOldOneAreLinked() {
        UUID id = UUID.randomUUID();
        given(billRepository.findByIdAndUserIdForUpdate(id, userId)).willReturn(Optional.of(stored(id, "Phone", 5)));
        given(billRepository.existsPaymentWithOtherCurrency(id, userId, "EUR")).willReturn(true);

        assertThatThrownBy(() -> service.update(id, request("Phone", 5, "eur", null)))
                .isInstanceOf(ConflictException.class)
                .hasMessage("This bill has payments in USD; unlink them before changing its currency");
        verify(billRepository, never()).update(any());
    }

    @Test
    void currencyMayChangeWithoutPaymentsInTheOldOne() {
        UUID id = UUID.randomUUID();
        given(billRepository.findByIdAndUserIdForUpdate(id, userId)).willReturn(Optional.of(stored(id, "Phone", 5)));
        given(billRepository.update(any())).willReturn(1);

        assertThat(service.update(id, request("Phone", 5, "EUR", null)).currency()).isEqualTo("EUR");
        verify(billRepository).existsPaymentWithOtherCurrency(id, userId, "EUR");
    }

    @Test
    void sameCurrencyInAnotherCaseSkipsThePaymentsCheck() {
        UUID id = UUID.randomUUID();
        given(billRepository.findByIdAndUserIdForUpdate(id, userId)).willReturn(Optional.of(stored(id, "Phone", 5)));
        given(billRepository.update(any())).willReturn(1);

        service.update(id, request("Phone", 6, "usd", null));

        verify(billRepository, never()).existsPaymentWithOtherCurrency(any(), any(), any());
    }

    @Test
    void updateReadsThePaymentsOfTheBill() {
        UUID id = UUID.randomUUID();
        given(billRepository.findByIdAndUserIdForUpdate(id, userId)).willReturn(Optional.of(stored(id, "Phone", 20)));
        given(billRepository.update(any())).willReturn(1);
        given(billRepository.findPaymentsByIdAndUserId(id, userId, LocalDate.of(2026, 10, 1))).willReturn(
                new BillPayments(LocalDate.of(2026, 12, 1), List.of(
                        new BillPayment(LocalDate.of(2026, 12, 1), new BigDecimal("45.50")))));

        BillResponse updated = service.update(id, request("Phone", 20, "USD", null));

        assertThat(updated.status()).isEqualTo(BillStatus.PAID);
        assertThat(updated.nextDueDate()).isEqualTo(LocalDate.of(2027, 1, 20));
    }

    @Test
    void listMapsBillsWithNextDueDate() {
        UUID phone = UUID.randomUUID();
        UUID rent = UUID.randomUUID();
        given(billRepository.findByUserIdOrderByName(userId))
                .willReturn(List.of(stored(phone, "Phone", 16), stored(rent, "Rent", 1)));

        List<BillResponse> bills = service.list();

        assertThat(bills).extracting(BillResponse::id).containsExactly(phone, rent);
        assertThat(bills.get(0).nextDueDate()).isEqualTo(LocalDate.of(2026, 12, 16)); // due today
        assertThat(bills.get(1).nextDueDate()).isEqualTo(LocalDate.of(2027, 1, 1));
        assertThat(bills.get(0).name()).isEqualTo("Phone");
        assertThat(bills.get(0).expectedAmount()).isEqualByComparingTo("45.50");
    }

    @Test
    void createTrimsNameUppercasesCurrencyAndSaves() {
        givenAccount(AccountType.CHECKING, "usd");

        BillResponse created = service.create(request("  Phone  ", 31, "usd", accountId));

        ArgumentCaptor<Bill> saved = ArgumentCaptor.forClass(Bill.class);
        verify(billRepository).save(saved.capture());
        Bill bill = saved.getValue();
        assertThat(bill.getId()).isNotNull();
        assertThat(bill.getUserId()).isEqualTo(userId);
        assertThat(bill.getName()).isEqualTo("Phone");
        assertThat(bill.getDueDay()).isEqualTo(31);
        assertThat(bill.getExpectedAmount()).isEqualByComparingTo("45.50");
        assertThat(bill.getCurrency()).isEqualTo("USD");
        assertThat(bill.getAccountId()).isEqualTo(accountId);
        assertThat(bill.getCreatedAt()).isEqualTo(Instant.parse("2026-12-16T12:00:00.123456Z"));
        assertThat(created.id()).isEqualTo(bill.getId());
        assertThat(created.currency()).isEqualTo("USD");
        assertThat(created.accountId()).isEqualTo(accountId);
        assertThat(created.nextDueDate()).isEqualTo(LocalDate.of(2026, 12, 31));
    }

    @Test
    void createWithoutAccountSkipsTheAccountCheck() {
        BillResponse created = service.create(new BillRequest("Rent", 1, new BigDecimal("1500"), "EUR", null));

        verifyNoInteractions(accountRepository);
        assertThat(created.expectedAmount()).hasToString("1500.00"); // as stored
        assertThat(created.accountId()).isNull();
        assertThat(created.nextDueDate()).isEqualTo(LocalDate.of(2027, 1, 1));
    }

    @Test
    void createWithDuplicateNameIsConflict() {
        willThrow(new DuplicateKeyException("dup")).given(billRepository).save(any());

        assertThatThrownBy(() -> service.create(request("Phone", 5, "USD", null)))
                .isInstanceOf(ConflictException.class)
                .hasMessage("Bill with this name already exists");
    }

    @Test
    void createWithAccountOfAnotherUserIsRejected() {
        given(accountRepository.findByIdAndUserIdForShare(accountId, userId)).willReturn(Optional.empty());

        assertThatThrownBy(() -> service.create(request("Phone", 5, "USD", accountId)))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("Account not found");
        verify(billRepository, never()).save(any());
    }

    @Test
    void createWithLoanAccountIsRejected() {
        givenAccount(AccountType.LOAN, "USD");

        assertThatThrownBy(() -> service.create(request("Phone", 5, "USD", accountId)))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("A loan cannot pay a bill");
        verify(billRepository, never()).save(any());
    }

    @Test
    void createWithArchivedAccountIsRejected() {
        givenAccount(AccountType.CHECKING, "USD", true);

        assertThatThrownBy(() -> service.create(request("Phone", 5, "USD", accountId)))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("An archived account cannot pay a bill");
        verify(billRepository, never()).save(any());
    }

    @Test
    void updateMayKeepTheArchivedAccountItAlreadyUses() {
        UUID id = UUID.randomUUID();
        Bill existing = stored(id, "Phone", 5).toBuilder().accountId(accountId).build();
        given(billRepository.findByIdAndUserIdForUpdate(id, userId)).willReturn(Optional.of(existing));
        givenAccount(AccountType.CHECKING, "USD", true);
        given(billRepository.update(any())).willReturn(1);

        BillResponse updated = service.update(id, request("Phone", 6, "USD", accountId));

        assertThat(updated.accountId()).isEqualTo(accountId);
        assertThat(updated.dueDay()).isEqualTo(6);
    }

    @Test
    void updateCannotSwitchToAnArchivedAccount() {
        UUID id = UUID.randomUUID();
        Bill existing = stored(id, "Phone", 5).toBuilder().accountId(UUID.randomUUID()).build();
        given(billRepository.findByIdAndUserIdForUpdate(id, userId)).willReturn(Optional.of(existing));
        givenAccount(AccountType.CHECKING, "USD", true);

        assertThatThrownBy(() -> service.update(id, request("Phone", 5, "USD", accountId)))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("An archived account cannot pay a bill");
        verify(billRepository, never()).update(any());
    }

    @Test
    void createWithOtherCurrencyThanTheAccountIsRejected() {
        givenAccount(AccountType.CREDIT, "USD");

        assertThatThrownBy(() -> service.create(request("Phone", 5, "EUR", accountId)))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("Bill currency must match the paying account's currency");
        verify(billRepository, never()).save(any());
    }

    @Test
    void updateReplacesFieldsAndKeepsCreatedAt() {
        UUID id = UUID.randomUUID();
        Bill existing = stored(id, "Phone", 5).toBuilder().accountId(accountId).build();
        given(billRepository.findByIdAndUserIdForUpdate(id, userId)).willReturn(Optional.of(existing));
        given(billRepository.update(any())).willReturn(1);

        BillResponse updated = service.update(id, request(" Mobile ", 10, "eur", null));

        ArgumentCaptor<Bill> saved = ArgumentCaptor.forClass(Bill.class);
        verify(billRepository).update(saved.capture());
        Bill bill = saved.getValue();
        assertThat(bill.getId()).isEqualTo(id);
        assertThat(bill.getUserId()).isEqualTo(userId);
        assertThat(bill.getName()).isEqualTo("Mobile");
        assertThat(bill.getDueDay()).isEqualTo(10);
        assertThat(bill.getCurrency()).isEqualTo("EUR");
        assertThat(bill.getAccountId()).isNull(); // full replace clears the account
        assertThat(bill.getCreatedAt()).isEqualTo(existing.getCreatedAt());
        assertThat(updated.createdAt()).isEqualTo(existing.getCreatedAt());
        assertThat(updated.nextDueDate()).isEqualTo(LocalDate.of(2027, 1, 10));
        verifyNoInteractions(accountRepository);
    }

    @Test
    void updateChecksTheNewAccount() {
        UUID id = UUID.randomUUID();
        given(billRepository.findByIdAndUserIdForUpdate(id, userId)).willReturn(Optional.of(stored(id, "Phone", 5)));
        givenAccount(AccountType.LOAN, "USD");

        assertThatThrownBy(() -> service.update(id, request("Phone", 5, "USD", accountId)))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("A loan cannot pay a bill");
        verify(billRepository, never()).update(any());
    }

    @Test
    void updateLocksTheNewAccountBeforeTheBill() {
        UUID id = UUID.randomUUID();
        given(billRepository.findByIdAndUserIdForUpdate(id, userId)).willReturn(Optional.of(stored(id, "Phone", 5)));
        givenAccount(AccountType.CHECKING, "USD");
        given(billRepository.update(any())).willReturn(1);

        service.update(id, request("Phone", 5, "USD", accountId));

        // The order a transaction save takes (its account, then the bill FOR SHARE): the reverse could deadlock.
        InOrder inOrder = inOrder(accountRepository, billRepository);
        inOrder.verify(accountRepository).findByIdAndUserIdForShare(accountId, userId);
        inOrder.verify(billRepository).findByIdAndUserIdForUpdate(id, userId);
        inOrder.verify(billRepository).update(any());
    }

    @Test
    void updateOfMissingBillIsNotFoundEvenWithAMissingAccount() {
        UUID id = UUID.randomUUID();
        given(billRepository.findByIdAndUserIdForUpdate(id, userId)).willReturn(Optional.empty());
        given(accountRepository.findByIdAndUserIdForShare(accountId, userId)).willReturn(Optional.empty());

        assertThatThrownBy(() -> service.update(id, request("Phone", 5, "USD", accountId)))
                .isInstanceOf(NotFoundException.class)
                .hasMessage("Bill not found");
        verify(billRepository, never()).update(any());
    }

    @Test
    void updateOfMissingBillIsNotFound() {
        UUID id = UUID.randomUUID();
        given(billRepository.findByIdAndUserIdForUpdate(id, userId)).willReturn(Optional.empty());

        assertThatThrownBy(() -> service.update(id, request("Phone", 5, "USD", null)))
                .isInstanceOf(NotFoundException.class)
                .hasMessage("Bill not found");
        verify(billRepository, never()).update(any());
    }

    @Test
    void updateOfBillDeletedMeanwhileIsNotFound() {
        UUID id = UUID.randomUUID();
        given(billRepository.findByIdAndUserIdForUpdate(id, userId)).willReturn(Optional.of(stored(id, "Phone", 5)));
        given(billRepository.update(any())).willReturn(0);

        assertThatThrownBy(() -> service.update(id, request("Phone", 5, "USD", null)))
                .isInstanceOf(NotFoundException.class)
                .hasMessage("Bill not found");
    }

    @Test
    void updateWithDuplicateNameIsConflict() {
        UUID id = UUID.randomUUID();
        given(billRepository.findByIdAndUserIdForUpdate(id, userId)).willReturn(Optional.of(stored(id, "Phone", 5)));
        willThrow(new DuplicateKeyException("dup")).given(billRepository).update(any());

        assertThatThrownBy(() -> service.update(id, request("Rent", 5, "USD", null)))
                .isInstanceOf(ConflictException.class)
                .hasMessage("Bill with this name already exists");
    }

    @Test
    void deleteIsScopedToTheUser() {
        UUID id = UUID.randomUUID();

        service.delete(id);

        InOrder inOrder = inOrder(billRepository);
        inOrder.verify(billRepository).lockPaymentsByIdAndUserId(id, userId); // before the bill, as a transaction edit
        inOrder.verify(billRepository).deleteByIdAndUserId(id, userId);
    }
}
