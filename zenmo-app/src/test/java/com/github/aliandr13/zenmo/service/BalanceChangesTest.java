package com.github.aliandr13.zenmo.service;

import com.github.aliandr13.zenmo.account.AccountRepository;
import com.github.aliandr13.zenmo.transaction.BalanceChanges;
import com.github.aliandr13.zenmo.transaction.Transaction;
import com.github.aliandr13.zenmo.transaction.TransactionStatus;
import java.math.BigDecimal;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InOrder;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

@ExtendWith(MockitoExtension.class)
class BalanceChangesTest {

    private static final UUID USER = UUID.randomUUID();
    private static final UUID LOW = new UUID(0, 1);
    private static final UUID HIGH = new UUID(0, 2);

    @Mock
    private AccountRepository accountRepository;

    @Test
    void appliesInAscendingAccountIdOrder() {
        new BalanceChanges()
                .add(txn(HIGH, "100.00", TransactionStatus.POSTED))
                .add(txn(LOW, "-100.00", TransactionStatus.POSTED))
                .applyTo(accountRepository, USER);

        InOrder inOrder = inOrder(accountRepository);
        inOrder.verify(accountRepository).adjustBalance(LOW, USER, new BigDecimal("-100.00"));
        inOrder.verify(accountRepository).adjustBalance(HIGH, USER, new BigDecimal("100.00"));
    }

    @Test
    void netsChangesPerAccountAndSkipsZero() {
        new BalanceChanges()
                .reverse(txn(LOW, "-50.00", TransactionStatus.POSTED))
                .add(txn(LOW, "-50.00", TransactionStatus.POSTED))
                .reverse(txn(HIGH, "10.00", TransactionStatus.POSTED))
                .add(txn(HIGH, "25.00", TransactionStatus.POSTED))
                .applyTo(accountRepository, USER);

        verify(accountRepository, never()).adjustBalance(LOW, USER, BigDecimal.ZERO);
        verify(accountRepository).adjustBalance(HIGH, USER, new BigDecimal("15.00"));
        verify(accountRepository).adjustBalance(any(), any(), any());
    }

    @Test
    void ignoresPendingTransactions() {
        new BalanceChanges()
                .add(txn(LOW, "-50.00", TransactionStatus.PENDING))
                .reverse(txn(HIGH, "20.00", TransactionStatus.PENDING))
                .applyTo(accountRepository, USER);

        verifyNoInteractions(accountRepository);
    }

    private static Transaction txn(UUID accountId, String amount, TransactionStatus status) {
        return Transaction.builder()
                .id(UUID.randomUUID())
                .userId(USER)
                .accountId(accountId)
                .amount(new BigDecimal(amount))
                .status(status)
                .build();
    }
}
