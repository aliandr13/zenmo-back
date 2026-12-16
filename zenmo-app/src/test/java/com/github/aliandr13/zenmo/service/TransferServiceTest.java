package com.github.aliandr13.zenmo.service;

import com.github.aliandr13.zenmo.account.Account;
import com.github.aliandr13.zenmo.account.AccountType;
import com.github.aliandr13.zenmo.common.ConflictException;
import com.github.aliandr13.zenmo.common.NotFoundException;
import com.github.aliandr13.zenmo.repository.AccountRepository;
import com.github.aliandr13.zenmo.security.AuthFacade;
import com.github.aliandr13.zenmo.security.CurrentUser;
import com.github.aliandr13.zenmo.transaction.Transaction;
import com.github.aliandr13.zenmo.transaction.TransactionRepository;
import com.github.aliandr13.zenmo.transaction.TransactionStatus;
import com.github.aliandr13.zenmo.transfer.TransferService;
import com.github.aliandr13.zenmo.transfer.dto.TransferRequest;
import com.github.aliandr13.zenmo.transfer.dto.TransferResponse;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

@ExtendWith(MockitoExtension.class)
class TransferServiceTest {

    private static final LocalDate DAY = LocalDate.of(2026, 12, 1);

    @Mock
    private TransactionRepository transactionRepository;

    @Mock
    private AccountRepository accountRepository;

    @Mock
    private AuthFacade authFacade;

    @InjectMocks
    private TransferService transferService;

    private final UUID userId = UUID.randomUUID();
    private final UUID checking = new UUID(0, 1);
    private final UUID card = new UUID(0, 2);
    private final UUID transferId = UUID.randomUUID();

    @BeforeEach
    void setUp() {
        given(authFacade.currentUser()).willReturn(new CurrentUser(userId, "user@example.com"));
    }

    @Test
    void createPostedSavesTwoLegsAndMovesBothBalances() {
        givenAccount(checking, "USD", false);
        givenAccount(card, "USD", false);

        TransferResponse response = transferService.create(request(checking, card, "200.00", TransactionStatus.POSTED));

        ArgumentCaptor<Transaction> saved = ArgumentCaptor.forClass(Transaction.class);
        verify(transactionRepository, times(2)).save(saved.capture());
        Transaction out = saved.getAllValues().get(0);
        Transaction in = saved.getAllValues().get(1);
        assertThat(out.getAccountId()).isEqualTo(checking);
        assertThat(out.getAmount()).isEqualByComparingTo("-200.00");
        assertThat(in.getAccountId()).isEqualTo(card);
        assertThat(in.getAmount()).isEqualByComparingTo("200.00");
        assertThat(out.getTransferId()).isNotNull().isEqualTo(in.getTransferId()).isEqualTo(response.id());
        assertThat(out.getCategoryId()).isNull();
        assertThat(out.getMerchant()).isNull();
        assertThat(out.getCurrency()).isEqualTo("USD");
        assertThat(out.getPostDate()).isEqualTo(DAY);
        assertThat(out.getDescription()).isEqualTo("Card payment");

        verify(accountRepository).adjustBalance(checking, userId, new BigDecimal("-200.00"));
        verify(accountRepository).adjustBalance(card, userId, new BigDecimal("200.00"));

        assertThat(response.fromAccountId()).isEqualTo(checking);
        assertThat(response.toAccountId()).isEqualTo(card);
        assertThat(response.outTransactionId()).isEqualTo(out.getId());
        assertThat(response.inTransactionId()).isEqualTo(in.getId());
        assertThat(response.amount()).isEqualByComparingTo("200.00");
        assertThat(response.currency()).isEqualTo("USD");
        assertThat(response.status()).isEqualTo(TransactionStatus.POSTED);
        // Stored as TIMESTAMPTZ (microseconds); Linux clocks have nanoseconds, so it must be truncated.
        assertThat(response.createdAt().getNano() % 1000).isZero();
    }

    @Test
    void createPendingDoesNotChangeBalancesAndDropsPostDate() {
        givenAccount(checking, "USD", false);
        givenAccount(card, "USD", false);

        TransferResponse response = transferService.create(request(checking, card, "200.00", TransactionStatus.PENDING));

        assertThat(response.postDate()).isNull();
        verify(accountRepository, never()).adjustBalance(any(), any(), any());
    }

    @Test
    void createRejectsSameAccount() {
        assertThatThrownBy(() -> transferService.create(
                request(checking, checking, "1.00", TransactionStatus.POSTED)))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("Cannot transfer to the same account");
        verify(transactionRepository, never()).save(any());
    }

    @Test
    void createRejectsMissingSourceAccount() {
        given(accountRepository.findByIdAndUserId(checking, userId)).willReturn(Optional.empty());

        assertThatThrownBy(() -> transferService.create(request(checking, card, "1.00", TransactionStatus.POSTED)))
                .isInstanceOf(NotFoundException.class)
                .hasMessage("Source account not found");
    }

    @Test
    void createRejectsMissingDestinationAccount() {
        givenAccount(checking, "USD", false);
        given(accountRepository.findByIdAndUserId(card, userId)).willReturn(Optional.empty());

        assertThatThrownBy(() -> transferService.create(request(checking, card, "1.00", TransactionStatus.POSTED)))
                .isInstanceOf(NotFoundException.class)
                .hasMessage("Destination account not found");
    }

    @Test
    void createRejectsArchivedSource() {
        givenAccount(checking, "USD", true);
        givenAccount(card, "USD", false);

        assertThatThrownBy(() -> transferService.create(request(checking, card, "1.00", TransactionStatus.POSTED)))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("Cannot transfer from an archived account");
    }

    @Test
    void createRejectsArchivedDestination() {
        givenAccount(checking, "USD", false);
        givenAccount(card, "USD", true);

        assertThatThrownBy(() -> transferService.create(request(checking, card, "1.00", TransactionStatus.POSTED)))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("Cannot transfer to an archived account");
    }

    @Test
    void createRejectsTransfersFromOrToALoan() {
        UUID loan = new UUID(0, 9);
        givenAccount(checking, "USD", false);
        given(accountRepository.findByIdAndUserId(loan, userId)).willReturn(Optional.of(Account.builder()
                .id(loan).userId(userId).name("Car").type(AccountType.LOAN).currency("USD")
                .currentBalance(new BigDecimal("-100.00")).createdAt(Instant.now()).build()));

        assertThatThrownBy(() -> transferService.create(request(checking, loan, "1.00", TransactionStatus.POSTED)))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("Money moves on a loan only through its loan payments");
        assertThatThrownBy(() -> transferService.create(request(loan, checking, "1.00", TransactionStatus.POSTED)))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("Money moves on a loan only through its loan payments");
        verify(transactionRepository, never()).save(any());
    }

    @Test
    void createRejectsDifferentCurrencies() {
        givenAccount(checking, "USD", false);
        givenAccount(card, "EUR", false);

        assertThatThrownBy(() -> transferService.create(request(checking, card, "1.00", TransactionStatus.POSTED)))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("different currencies");
    }

    @Test
    void createRejectsPostedWithoutPostDate() {
        givenAccount(checking, "USD", false);
        givenAccount(card, "USD", false);
        TransferRequest r = new TransferRequest(checking, card, BigDecimal.ONE, DAY, null, null,
                TransactionStatus.POSTED);

        assertThatThrownBy(() -> transferService.create(r))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("Posted date is required when status is POSTED");
    }

    @Test
    void createRejectsPostDateBeforeTransactionDate() {
        givenAccount(checking, "USD", false);
        givenAccount(card, "USD", false);
        TransferRequest r = new TransferRequest(checking, card, BigDecimal.ONE, DAY, DAY.minusDays(1), null,
                TransactionStatus.POSTED);

        assertThatThrownBy(() -> transferService.create(r))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("Posted date cannot be before the transaction date");
    }

    @Test
    void getReturnsTransferFromLegs() {
        given(transactionRepository.findByTransferIdAndUserId(transferId, userId)).willReturn(List.of(
                leg(checking, "-75.00", TransactionStatus.POSTED), leg(card, "75.00", TransactionStatus.POSTED)));

        TransferResponse response = transferService.get(transferId);

        assertThat(response.id()).isEqualTo(transferId);
        assertThat(response.fromAccountId()).isEqualTo(checking);
        assertThat(response.toAccountId()).isEqualTo(card);
        assertThat(response.amount()).isEqualByComparingTo("75.00");
    }

    @Test
    void getWithOneLegLeftHasNullAccount() {
        given(transactionRepository.findByTransferIdAndUserId(transferId, userId))
                .willReturn(List.of(leg(card, "75.00", TransactionStatus.POSTED)));

        TransferResponse response = transferService.get(transferId);

        assertThat(response.fromAccountId()).isNull();
        assertThat(response.outTransactionId()).isNull();
        assertThat(response.toAccountId()).isEqualTo(card);
    }

    @Test
    void getMissingThrowsNotFound() {
        given(transactionRepository.findByTransferIdAndUserId(transferId, userId)).willReturn(List.of());

        assertThatThrownBy(() -> transferService.get(transferId))
                .isInstanceOf(NotFoundException.class)
                .hasMessage("Transfer not found");
    }

    @Test
    void updateAmountAdjustsBothAccountsByDifference() {
        Transaction oldOut = leg(checking, "-100.00", TransactionStatus.POSTED);
        Transaction oldIn = leg(card, "100.00", TransactionStatus.POSTED);
        given(transactionRepository.findByTransferIdAndUserIdForUpdate(transferId, userId))
                .willReturn(List.of(oldOut, oldIn));
        givenAccount(checking, "USD", false);
        givenAccount(card, "USD", false);
        given(transactionRepository.update(any(Transaction.class))).willReturn(1);

        TransferResponse response = transferService.update(transferId,
                request(checking, card, "150.00", TransactionStatus.POSTED));

        verify(accountRepository).adjustBalance(checking, userId, new BigDecimal("-50.00"));
        verify(accountRepository).adjustBalance(card, userId, new BigDecimal("50.00"));
        verify(accountRepository, times(2)).adjustBalance(any(), any(), any());
        assertThat(response.outTransactionId()).isEqualTo(oldOut.getId());
        assertThat(response.inTransactionId()).isEqualTo(oldIn.getId());
        assertThat(response.amount()).isEqualByComparingTo("150.00");
    }

    @Test
    void updatePendingToPostedAppliesBalances() {
        given(transactionRepository.findByTransferIdAndUserIdForUpdate(transferId, userId)).willReturn(List.of(
                leg(checking, "-100.00", TransactionStatus.PENDING), leg(card, "100.00", TransactionStatus.PENDING)));
        givenAccount(checking, "USD", false);
        givenAccount(card, "USD", false);
        given(transactionRepository.update(any(Transaction.class))).willReturn(1);

        transferService.update(transferId, request(checking, card, "100.00", TransactionStatus.POSTED));

        verify(accountRepository).adjustBalance(checking, userId, new BigDecimal("-100.00"));
        verify(accountRepository).adjustBalance(card, userId, new BigDecimal("100.00"));
    }

    @Test
    void updateAllowsArchivedAccountAlreadyInTransfer() {
        given(transactionRepository.findByTransferIdAndUserIdForUpdate(transferId, userId)).willReturn(List.of(
                leg(checking, "-100.00", TransactionStatus.POSTED), leg(card, "100.00", TransactionStatus.POSTED)));
        givenAccount(checking, "USD", true);
        givenAccount(card, "USD", true);
        given(transactionRepository.update(any(Transaction.class))).willReturn(1);

        transferService.update(transferId, request(checking, card, "100.00", TransactionStatus.POSTED));

        verify(transactionRepository, times(2)).update(any(Transaction.class));
        verify(accountRepository, never()).adjustBalance(any(), any(), any());
    }

    @Test
    void updateMissingThrowsNotFound() {
        given(transactionRepository.findByTransferIdAndUserIdForUpdate(transferId, userId)).willReturn(List.of());

        assertThatThrownBy(() -> transferService.update(transferId,
                request(checking, card, "1.00", TransactionStatus.POSTED)))
                .isInstanceOf(NotFoundException.class);
    }

    @Test
    void updateIncompleteTransferThrowsConflict() {
        given(transactionRepository.findByTransferIdAndUserIdForUpdate(transferId, userId))
                .willReturn(List.of(leg(card, "100.00", TransactionStatus.POSTED)));

        assertThatThrownBy(() -> transferService.update(transferId,
                request(checking, card, "1.00", TransactionStatus.POSTED)))
                .isInstanceOf(ConflictException.class);
        verify(transactionRepository, never()).update(any());
    }

    @Test
    void updateRowGoneThrowsNotFound() {
        given(transactionRepository.findByTransferIdAndUserIdForUpdate(transferId, userId)).willReturn(List.of(
                leg(checking, "-100.00", TransactionStatus.POSTED), leg(card, "100.00", TransactionStatus.POSTED)));
        givenAccount(checking, "USD", false);
        givenAccount(card, "USD", false);
        given(transactionRepository.update(any(Transaction.class))).willReturn(0);

        assertThatThrownBy(() -> transferService.update(transferId,
                request(checking, card, "1.00", TransactionStatus.POSTED)))
                .isInstanceOf(NotFoundException.class);
        verify(accountRepository, never()).adjustBalance(any(), any(), any());
    }

    @Test
    void deleteReversesPostedLegs() {
        given(transactionRepository.findByTransferIdAndUserIdForUpdate(transferId, userId)).willReturn(List.of(
                leg(checking, "-100.00", TransactionStatus.POSTED), leg(card, "100.00", TransactionStatus.POSTED)));

        transferService.delete(transferId);

        verify(transactionRepository).deleteByTransferIdAndUserId(transferId, userId);
        verify(accountRepository).adjustBalance(checking, userId, new BigDecimal("100.00"));
        verify(accountRepository).adjustBalance(card, userId, new BigDecimal("-100.00"));
    }

    @Test
    void updateAndDeleteRejectLoanPaymentTransferWithConflict() {
        Transaction out = leg(checking, "-100.00", TransactionStatus.POSTED);
        Transaction in = leg(card, "100.00", TransactionStatus.POSTED);
        out.setLoanPaymentId(UUID.randomUUID());
        in.setLoanPaymentId(out.getLoanPaymentId());
        given(transactionRepository.findByTransferIdAndUserIdForUpdate(transferId, userId))
                .willReturn(List.of(out, in));

        assertThatThrownBy(() -> transferService.update(transferId,
                request(checking, card, "50.00", TransactionStatus.POSTED)))
                .isInstanceOf(ConflictException.class)
                .hasMessageContaining("part of a loan payment");
        assertThatThrownBy(() -> transferService.delete(transferId))
                .isInstanceOf(ConflictException.class)
                .hasMessageContaining("part of a loan payment");

        verify(transactionRepository, never()).update(any());
        verify(transactionRepository, never()).deleteByTransferIdAndUserId(any(), any());
        verify(accountRepository, never()).adjustBalance(any(), any(), any());
    }

    @Test
    void deleteMissingIsNoOp() {
        given(transactionRepository.findByTransferIdAndUserIdForUpdate(transferId, userId)).willReturn(List.of());

        transferService.delete(transferId);

        verify(transactionRepository, never()).deleteByTransferIdAndUserId(any(), any());
        verify(accountRepository, never()).adjustBalance(any(), any(), any());
    }

    private void givenAccount(UUID accountId, String currency, boolean archived) {
        Account account = Account.builder()
                .id(accountId)
                .userId(userId)
                .name("Acc")
                .type(AccountType.CHECKING)
                .currency(currency)
                .currentBalance(BigDecimal.ZERO)
                .archived(archived)
                .createdAt(Instant.now())
                .build();
        given(accountRepository.findByIdAndUserId(accountId, userId)).willReturn(Optional.of(account));
    }

    private static TransferRequest request(UUID from, UUID to, String amount, TransactionStatus status) {
        return new TransferRequest(from, to, new BigDecimal(amount), DAY, DAY, " Card payment ", status);
    }

    private Transaction leg(UUID accountId, String amount, TransactionStatus status) {
        return Transaction.builder()
                .id(UUID.randomUUID())
                .userId(userId)
                .accountId(accountId)
                .transactionDate(DAY)
                .postDate(status == TransactionStatus.POSTED ? DAY : null)
                .amount(new BigDecimal(amount))
                .currency("USD")
                .status(status)
                .createdAt(Instant.now())
                .transferId(transferId)
                .build();
    }
}
