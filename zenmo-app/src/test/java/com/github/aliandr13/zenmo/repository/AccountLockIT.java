package com.github.aliandr13.zenmo.repository;

import com.github.aliandr13.zenmo.account.AccountRepository;
import com.github.aliandr13.zenmo.support.PostgresTestcontainer;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.context.ImportTestcontainers;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.support.TransactionTemplate;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * What {@link AccountRepository#findByIdAndUserIdForUpdate} blocks (#35): balance updates and deletes of the account
 * wait for it, but inserting a row that references the account does not (an insert takes {@code FOR KEY SHARE} on the
 * account, which {@code FOR NO KEY UPDATE} lets through and {@code FOR UPDATE} would not), so an edit holding the
 * lock can't deadlock with a transfer being created on the same accounts.
 *
 * <p>The lock is held in this thread's transaction; the other statements run on another thread, i.e. on another
 * connection, in their own transaction. The test profile's {@code lock_timeout=1s} ends one that has to wait.
 */
@SpringBootTest
@ImportTestcontainers(PostgresTestcontainer.class)
@ActiveProfiles("test")
class AccountLockIT {

    private final UUID userId = UUID.randomUUID();
    private final UUID accountId = UUID.randomUUID();

    @Autowired
    private AccountRepository accountRepository;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private TransactionTemplate transactionTemplate;

    @BeforeEach
    void setUp() {
        jdbcTemplate.update("INSERT INTO app_user (id, email, password_hash) VALUES (?, ?, 'hash')",
                userId, userId + "@test.example");
        jdbcTemplate.update("INSERT INTO account (id, user_id, name, type, currency) VALUES (?, ?, 'Lock', 'CHECKING', "
                + "'USD')", accountId, userId);
    }

    @AfterEach
    void tearDown() {
        // Cascades to the account and its transactions.
        jdbcTemplate.update("DELETE FROM app_user WHERE id = ?", userId);
    }

    @Test
    void insertOfARowReferencingTheLockedAccountIsNotBlocked() {
        transactionTemplate.executeWithoutResult(status -> {
            assertThat(accountRepository.findByIdAndUserIdForUpdate(accountId, userId)).isPresent();

            int inserted = onOtherConnection(() -> jdbcTemplate.update(
                    "INSERT INTO transactions (user_id, account_id, transaction_date, amount, currency, status) "
                            + "VALUES (?, ?, ?, -5.00, 'USD', 'PENDING')", userId, accountId, LocalDate.now()));

            assertThat(inserted).isEqualTo(1);
        });
    }

    @Test
    void balanceUpdateOfTheLockedAccountWaits() {
        transactionTemplate.executeWithoutResult(status -> {
            assertThat(accountRepository.findByIdAndUserIdForUpdate(accountId, userId)).isPresent();

            assertThatThrownBy(() -> onOtherConnection(() -> {
                accountRepository.adjustBalance(accountId, userId, BigDecimal.ONE);
                return null;
            })).hasStackTraceContaining("lock timeout");
        });
    }

    @Test
    void deleteOfTheLockedAccountWaits() {
        transactionTemplate.executeWithoutResult(status -> {
            assertThat(accountRepository.findByIdAndUserIdForUpdate(accountId, userId)).isPresent();

            assertThatThrownBy(() -> onOtherConnection(() -> jdbcTemplate.update(
                    "DELETE FROM account WHERE id = ?", accountId)))
                    .hasStackTraceContaining("lock timeout");
        });
    }

    private static <T> T onOtherConnection(Supplier<T> statement) {
        try {
            // The upper bound only catches a hang; a blocked statement ends after lock_timeout (1s).
            return CompletableFuture.supplyAsync(statement).get(15, TimeUnit.SECONDS);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }
}
