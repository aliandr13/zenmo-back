package com.github.aliandr13.zenmo.integration;

import com.github.aliandr13.zenmo.account.dto.AccountPatchRequest;
import com.github.aliandr13.zenmo.account.dto.AccountRequest;
import com.github.aliandr13.zenmo.account.dto.AccountResponse;
import com.github.aliandr13.zenmo.auth.dto.LoginRequest;
import com.github.aliandr13.zenmo.auth.dto.RegisterRequest;
import com.github.aliandr13.zenmo.auth.dto.TokensResponse;
import com.github.aliandr13.zenmo.common.ApiError;
import com.github.aliandr13.zenmo.common.ApiExceptionHandler;
import com.github.aliandr13.zenmo.support.PostgresTestcontainer;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.boot.testcontainers.context.ImportTestcontainers;
import org.springframework.dao.QueryTimeoutException;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.transaction.TransactionSystemException;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.RestClient;
import static com.github.aliandr13.zenmo.account.AccountType.CHECKING;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.catchException;

/**
 * The DB timeouts from {@code spring.datasource.hikari.*} (#16) reach the Postgres session and end a blocked or slow
 * request. The test profile uses {@code lock_timeout=1s} and {@code statement_timeout=3s}.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ImportTestcontainers(PostgresTestcontainer.class)
class DbTimeoutsIT {

    @LocalServerPort
    private int port;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private TransactionTemplate transactionTemplate;

    @Autowired
    private ApiExceptionHandler apiExceptionHandler;

    @Test
    void sessionHasConfiguredTimeouts() {
        assertThat(jdbcTemplate.queryForObject("SHOW lock_timeout", String.class)).isEqualTo("1s");
        assertThat(jdbcTemplate.queryForObject("SHOW statement_timeout", String.class)).isEqualTo("3s");
    }

    @Test
    void patchOfAccountLockedByAnotherTransactionFailsWith409AfterLockTimeout() {
        String token = loginAndGetToken();
        RestClient client = IntegrationTestRestClient.create();
        AccountResponse account = client.post()
                .uri(base() + "/api/accounts")
                .contentType(MediaType.APPLICATION_JSON)
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                .body(new AccountRequest("Locked", CHECKING, "USD", null, null, null, null))
                .retrieve()
                .body(AccountResponse.class);

        // Hold the row lock in this thread's transaction while the PATCH (a server thread) tries to take it
        transactionTemplate.executeWithoutResult(status -> {
            jdbcTemplate.queryForObject("SELECT id FROM account WHERE id = ? FOR UPDATE", UUID.class, account.id());
            long start = System.nanoTime();

            assertThatThrownBy(() -> client.patch()
                    .uri(base() + "/api/accounts/" + account.id())
                    .contentType(MediaType.APPLICATION_JSON)
                    .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                    .body(new AccountPatchRequest("Renamed", null, null, null, null, null, null))
                    .retrieve()
                    .toBodilessEntity())
                    .isInstanceOfSatisfying(HttpClientErrorException.Conflict.class, e ->
                            assertThat(e.getResponseBodyAsString()).contains("Please retry"));
            // It waited for the lock (lock_timeout=1s), then gave up; the upper bound only catches a hang
            assertThat((System.nanoTime() - start) / 1_000_000).isBetween(900L, 15_000L);
        });
    }

    @Test
    void queryRunningLongerThanStatementTimeoutIsCancelledAsQueryTimeout() {
        // ApiExceptionHandler maps QueryTimeoutException to 503
        assertThatThrownBy(() -> jdbcTemplate.queryForObject("SELECT pg_sleep(10)", String.class))
                .isInstanceOf(QueryTimeoutException.class)
                .hasMessageContaining("statement timeout");
    }

    @Test
    void connectionLostInsideTransactionIsMappedTo503() {
        // The backend dies mid-transaction; the rollback on the dead connection fails and replaces the original error
        Exception thrown = catchException(() -> transactionTemplate.executeWithoutResult(status ->
                jdbcTemplate.queryForObject("SELECT pg_terminate_backend(pg_backend_pid())", Boolean.class)));
        assertThat(thrown).isInstanceOf(TransactionSystemException.class);

        MockHttpServletRequest request = new MockHttpServletRequest("PATCH", "/api/accounts/1");
        ResponseEntity<ApiError> response =
                apiExceptionHandler.handleTransactionSystemFailure((TransactionSystemException) thrown, request);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);
    }

    private String base() {
        return "http://localhost:" + port;
    }

    private String loginAndGetToken() {
        String email = "timeouts-" + UUID.randomUUID() + "@example.com";
        RestClient client = IntegrationTestRestClient.create();
        client.post()
                .uri(base() + "/api/auth/register")
                .contentType(MediaType.APPLICATION_JSON)
                .body(new RegisterRequest(email, "password123"))
                .retrieve()
                .toBodilessEntity();
        TokensResponse tokens = client.post()
                .uri(base() + "/api/auth/login")
                .contentType(MediaType.APPLICATION_JSON)
                .body(new LoginRequest(email, "password123"))
                .retrieve()
                .body(TokensResponse.class);
        return tokens.accessToken();
    }
}
