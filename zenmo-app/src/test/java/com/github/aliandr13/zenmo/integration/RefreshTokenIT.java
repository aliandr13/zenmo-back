package com.github.aliandr13.zenmo.integration;

import com.github.aliandr13.zenmo.auth.AuthService;
import com.github.aliandr13.zenmo.auth.InvalidRefreshTokenException;
import com.github.aliandr13.zenmo.auth.dto.RegisterRequest;
import com.github.aliandr13.zenmo.support.PostgresTestcontainer;
import java.util.UUID;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.context.ImportTestcontainers;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Rotation of the refresh token under parallel requests.
 */
@SpringBootTest
@ImportTestcontainers(PostgresTestcontainer.class)
class RefreshTokenIT {

    private final String email = "refresh-" + UUID.randomUUID() + "@example.com";

    @Autowired
    private AuthService authService;

    @Autowired
    private TransactionTemplate transaction;

    @Autowired
    private JdbcTemplate jdbc;

    @AfterEach
    void deleteUser() {
        jdbc.update("DELETE FROM app_user WHERE email = ?", email);
    }

    @Test
    void parallelRefreshesOfOneTokenGiveOneSession() {
        String token = authService.register(new RegisterRequest(email, "password123")).refreshToken();
        try (var executor = Executors.newSingleThreadExecutor()) {
            Future<?> second = transaction.execute(status -> {
                authService.refresh(token);
                Future<?> started = executor.submit(() -> authService.refresh(token));
                awaitBlockedDelete();
                return started;
            });

            assertThatThrownBy(second::get).isInstanceOf(ExecutionException.class)
                    .hasCauseInstanceOf(InvalidRefreshTokenException.class);
        }
        assertThat(jdbc.queryForObject("SELECT count(*) FROM refresh_token r JOIN app_user u ON u.id = r.user_id "
                + "WHERE u.email = ?", Integer.class, email)).isEqualTo(1);
    }

    /** Waits until the second refresh waits for the token's row; below the lock timeout of 1 s in tests. */
    private void awaitBlockedDelete() {
        long deadline = System.nanoTime() + 900_000_000;
        int blocked = 0;
        while (blocked == 0 && System.nanoTime() < deadline) {
            jdbc.execute("SELECT pg_stat_clear_snapshot()"); // else the view stays the same within a transaction
            blocked = jdbc.queryForObject("SELECT count(*) FROM pg_stat_activity WHERE wait_event_type = 'Lock' "
                    + "AND query LIKE 'DELETE FROM refresh_token%'", Integer.class);
        }
        assertThat(blocked).as("waiting for the first refresh").isEqualTo(1);
    }
}
