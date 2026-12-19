package com.github.aliandr13.zenmo.repository;

import com.github.aliandr13.zenmo.bill.BillRepository;
import com.github.aliandr13.zenmo.support.PostgresTestcontainer;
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
 * The bill locks of #38: a transaction being linked share-locks the bill
 * ({@link BillRepository#findByIdAndUserIdForShare}), a bill update locks it first
 * ({@link BillRepository#findByIdAndUserIdForUpdate}), so a currency change and a link can't pass each other. Two
 * links at once don't wait for each other.
 *
 * <p>The first lock is held in this thread's transaction; the other statement runs on another thread (connection). The
 * test profile's {@code lock_timeout=1s} ends one that has to wait.
 */
@SpringBootTest
@ImportTestcontainers(PostgresTestcontainer.class)
@ActiveProfiles("test")
class BillLockIT {

    private final UUID userId = UUID.randomUUID();
    private final UUID billId = UUID.randomUUID();

    @Autowired
    private BillRepository billRepository;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private TransactionTemplate transactionTemplate;

    @BeforeEach
    void setUp() {
        jdbcTemplate.update("INSERT INTO app_user (id, email, password_hash) VALUES (?, ?, 'hash')",
                userId, userId + "@test.example");
        jdbcTemplate.update("INSERT INTO bills (id, user_id, name, due_day, expected_amount, currency) "
                + "VALUES (?, ?, 'Phone', 5, 10.00, 'USD')", billId, userId);
    }

    @AfterEach
    void tearDown() {
        // Cascades to the bill.
        jdbcTemplate.update("DELETE FROM app_user WHERE id = ?", userId);
    }

    @Test
    void billUpdateWaitsForALinkInProgress() {
        transactionTemplate.executeWithoutResult(status -> {
            assertThat(billRepository.findByIdAndUserIdForShare(billId, userId)).isPresent();

            assertThatThrownBy(() -> onOtherConnection(() -> billRepository.findByIdAndUserIdForUpdate(billId, userId)))
                    .hasStackTraceContaining("lock timeout");
        });
    }

    @Test
    void linkWaitsForABillUpdateInProgress() {
        transactionTemplate.executeWithoutResult(status -> {
            assertThat(billRepository.findByIdAndUserIdForUpdate(billId, userId)).isPresent();

            assertThatThrownBy(() -> onOtherConnection(() -> billRepository.findByIdAndUserIdForShare(billId, userId)))
                    .hasStackTraceContaining("lock timeout");
        });
    }

    @Test
    void twoLinksDoNotWaitForEachOther() {
        transactionTemplate.executeWithoutResult(status -> {
            assertThat(billRepository.findByIdAndUserIdForShare(billId, userId)).isPresent();

            assertThat(onOtherConnection(() -> billRepository.findByIdAndUserIdForShare(billId, userId))).isPresent();
        });
    }

    @Test
    void deleteWaitingForALinkedRowHasNotLockedTheBillYet() throws Exception {
        UUID accountId = UUID.randomUUID();
        UUID txnId = UUID.randomUUID();
        jdbcTemplate.update("INSERT INTO account (id, user_id, name, type, currency) VALUES (?, ?, 'Lock', 'CHECKING', "
                + "'USD')", accountId, userId);
        jdbcTemplate.update("INSERT INTO transactions (id, user_id, account_id, transaction_date, amount, currency, "
                + "status, bill_id) VALUES (?, ?, ?, CURRENT_DATE, -5.00, 'USD', 'PENDING', ?)",
                txnId, userId, accountId, billId);

        transactionTemplate.executeWithoutResult(status -> {
            // An edit of the linked transaction: its row is locked, then it reads the bill to check the link.
            jdbcTemplate.queryForList("SELECT id FROM transactions WHERE id = ? FOR UPDATE", UUID.class, txnId);
            CompletableFuture<Integer> delete = CompletableFuture.supplyAsync(() -> transactionTemplate.execute(s -> {
                billRepository.lockPaymentsByIdAndUserId(billId, userId); // waits for the edit's row
                return billRepository.deleteByIdAndUserId(billId, userId);
            }));
            waitUntilBlocked();

            // Not blocked (no deadlock): the delete holds nothing on the bill while it waits.
            assertThat(billRepository.findByIdAndUserIdForShare(billId, userId)).isPresent();
            assertThat(delete).isNotDone();
        });
    }

    /** Gives the statement started on the other connection time to reach its lock wait. */
    private static void waitUntilBlocked() {
        try {
            Thread.sleep(200);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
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
