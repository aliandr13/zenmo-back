package com.github.aliandr13.zenmo.service;

import com.github.aliandr13.zenmo.account.Account;
import com.github.aliandr13.zenmo.repository.AccountRepository;
import com.github.aliandr13.zenmo.transaction.AccountLocks;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InOrder;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

@ExtendWith(MockitoExtension.class)
class AccountLocksTest {

    private final UUID userId = UUID.randomUUID();

    @Mock
    private AccountRepository accountRepository;

    @Test
    void locksInAscendingIdOrderOnceEachSkippingNulls() {
        UUID first = new UUID(0, 1);
        UUID second = new UUID(0, 2);
        UUID third = new UUID(0, 3);
        Account a = Account.builder().id(first).build();
        Account c = Account.builder().id(third).build();
        given(accountRepository.findByIdAndUserIdForUpdate(first, userId)).willReturn(Optional.of(a));
        given(accountRepository.findByIdAndUserIdForUpdate(third, userId)).willReturn(Optional.of(c));
        given(accountRepository.findByIdAndUserIdForUpdate(second, userId)).willReturn(Optional.empty());

        Map<UUID, Account> locked = AccountLocks.lock(accountRepository, userId, third, null, first, second, third);

        InOrder inOrder = inOrder(accountRepository);
        inOrder.verify(accountRepository).findByIdAndUserIdForUpdate(first, userId);
        inOrder.verify(accountRepository).findByIdAndUserIdForUpdate(second, userId);
        inOrder.verify(accountRepository).findByIdAndUserIdForUpdate(third, userId);
        verify(accountRepository, times(3)).findByIdAndUserIdForUpdate(any(), any());
        // A missing account (second) is left out.
        assertThat(locked).containsOnly(Map.entry(first, a), Map.entry(third, c));
    }

    @Test
    void locksNothingForNoIds() {
        assertThat(AccountLocks.lock(accountRepository, userId, List.of())).isEmpty();
        assertThat(AccountLocks.lock(accountRepository, userId, (UUID) null)).isEmpty();
        verify(accountRepository, times(0)).findByIdAndUserIdForUpdate(any(), any());
    }
}
