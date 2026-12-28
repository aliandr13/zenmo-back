package com.github.aliandr13.zenmo.common;

import com.github.aliandr13.zenmo.auth.InvalidRefreshTokenException;
import com.github.aliandr13.zenmo.auth.RegistrationClosedException;
import com.github.aliandr13.zenmo.auth.TooManyAttemptsException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.ConstraintViolationException;
import java.sql.SQLException;
import java.time.Duration;
import java.util.List;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.dao.CannotAcquireLockException;
import org.springframework.dao.DataAccessException;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.dao.PessimisticLockingFailureException;
import org.springframework.dao.QueryTimeoutException;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.CannotGetJdbcConnectionException;
import org.springframework.jdbc.UncategorizedSQLException;
import org.springframework.jdbc.support.SQLErrorCodeSQLExceptionTranslator;
import org.springframework.jdbc.support.SQLExceptionSubclassTranslator;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.AuthenticationCredentialsNotFoundException;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.core.userdetails.UsernameNotFoundException;
import org.springframework.transaction.CannotCreateTransactionException;
import org.springframework.transaction.TransactionSystemException;
import org.springframework.validation.BeanPropertyBindingResult;
import org.springframework.validation.FieldError;
import org.springframework.web.HttpRequestMethodNotSupportedException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.mock;

class ApiExceptionHandlerTest {

    private final ApiExceptionHandler handler = new ApiExceptionHandler();

    @Test
    void handleMethodNotSupportedReturns405WithAllowHeader() {
        HttpRequestMethodNotSupportedException ex =
                new HttpRequestMethodNotSupportedException("PUT", List.of("GET", "PATCH", "DELETE"));
        HttpServletRequest request = mock(HttpServletRequest.class);
        given(request.getRequestURI()).willReturn("/api/accounts/1");

        ResponseEntity<ApiError> response = handler.handleMethodNotSupported(ex, request);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.METHOD_NOT_ALLOWED);
        assertThat(response.getHeaders().getAllow()).contains(HttpMethod.PATCH);
        assertThat(response.getBody()).isNotNull();
        assertThat(response.getBody().status()).isEqualTo(405);
        assertThat(response.getBody().path()).isEqualTo("/api/accounts/1");
    }

    @Test
    void handleValidationBuildsBadRequestWithFieldErrors() {
        BeanPropertyBindingResult bindingResult = new BeanPropertyBindingResult(new Object(), "target");
        bindingResult.addError(new FieldError("target", "email", "must not be blank"));
        MethodArgumentNotValidException ex =
                new MethodArgumentNotValidException(null, bindingResult);

        HttpServletRequest request = mock(HttpServletRequest.class);
        given(request.getRequestURI()).willReturn("/api/auth/register");

        ResponseEntity<ApiError> response = handler.handleValidation(ex, request);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        ApiError body = response.getBody();
        assertThat(body).isNotNull();
        assertThat(body.status()).isEqualTo(HttpStatus.BAD_REQUEST.value());
        assertThat(body.path()).isEqualTo("/api/auth/register");
        assertThat(body.fieldErrors()).containsEntry("email", "must not be blank");
    }

    @Test
    void handleConstraintReturnsBadRequest() {
        ConstraintViolationException ex = new ConstraintViolationException("invalid", null);
        HttpServletRequest request = mock(HttpServletRequest.class);
        given(request.getRequestURI()).willReturn("/path");

        ResponseEntity<ApiError> response = handler.handleConstraint(ex, request);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(response.getBody()).isNotNull();
        assertThat(response.getBody().message()).contains("invalid");
    }

    @Test
    void handleAuthenticationCredentialsNotFoundReturnsUnauthorized() {
        AuthenticationCredentialsNotFoundException ex =
                new AuthenticationCredentialsNotFoundException("no auth");
        HttpServletRequest request = mock(HttpServletRequest.class);
        given(request.getRequestURI()).willReturn("/api/auth/me");

        ResponseEntity<ApiError> response = handler.handleAuthenticationCredentialsNotFound(ex, request);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
        ApiError body = response.getBody();
        assertThat(body).isNotNull();
        assertThat(body.status()).isEqualTo(HttpStatus.UNAUTHORIZED.value());
        assertThat(body.message()).isEqualTo("Unauthorized");
    }

    @Test
    void handleBadCredentialsReturnsUnauthorizedWithInvalidCredentialsMessage() {
        BadCredentialsException ex = new BadCredentialsException("Bad credentials");
        HttpServletRequest request = mock(HttpServletRequest.class);
        given(request.getRequestURI()).willReturn("/api/auth/login");

        ResponseEntity<ApiError> response = handler.handleBadCredentials(ex, request);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
        ApiError body = response.getBody();
        assertThat(body).isNotNull();
        assertThat(body.message()).isEqualTo("Invalid credentials");
    }

    @Test
    void handleInvalidRefreshTokenReturnsUnauthorizedWithMessage() {
        HttpServletRequest request = mock(HttpServletRequest.class);
        given(request.getRequestURI()).willReturn("/api/auth/refresh");

        ResponseEntity<ApiError> response = handler.handleInvalidRefreshToken(
                new InvalidRefreshTokenException("Refresh token expired or revoked"), request);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
        assertThat(response.getBody()).isNotNull();
        assertThat(response.getBody().message()).isEqualTo("Refresh token expired or revoked");
        assertThat(response.getBody().path()).isEqualTo("/api/auth/refresh");
    }

    @Test
    void handleUsernameNotFoundReturnsUnauthorizedWithInvalidCredentialsMessage() {
        UsernameNotFoundException ex = new UsernameNotFoundException("User not found");
        HttpServletRequest request = mock(HttpServletRequest.class);
        given(request.getRequestURI()).willReturn("/api/auth/login");

        ResponseEntity<ApiError> response = handler.handleUsernameNotFound(ex, request);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
        ApiError body = response.getBody();
        assertThat(body).isNotNull();
        assertThat(body.message()).isEqualTo("Invalid credentials");
    }

    @Test
    void handleAccessDeniedReturnsForbidden() {
        AccessDeniedException ex = new AccessDeniedException("denied");
        HttpServletRequest request = mock(HttpServletRequest.class);
        given(request.getRequestURI()).willReturn("/secure");

        ResponseEntity<ApiError> response = handler.handleAccessDenied(ex, request);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
        assertThat(response.getBody()).isNotNull();
        assertThat(response.getBody().status()).isEqualTo(HttpStatus.FORBIDDEN.value());
    }

    @Test
    void handleNotFoundReturns404() {
        NotFoundException ex = new NotFoundException("not here");
        HttpServletRequest request = mock(HttpServletRequest.class);
        given(request.getRequestURI()).willReturn("/missing");

        ResponseEntity<ApiError> response = handler.handleNotFound(ex, request);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(response.getBody()).isNotNull();
        assertThat(response.getBody().status()).isEqualTo(HttpStatus.NOT_FOUND.value());
    }

    @Test
    void handleIllegalArgumentReturnsBadRequest() {
        IllegalArgumentException ex = new IllegalArgumentException("bad arg");
        HttpServletRequest request = mock(HttpServletRequest.class);
        given(request.getRequestURI()).willReturn("/path");

        ResponseEntity<ApiError> response = handler.handleIllegalArgument(ex, request);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(response.getBody()).isNotNull();
        assertThat(response.getBody().message()).contains("bad arg");
    }

    @Test
    void handleDuplicateKeyReturnsConflictWithoutDatabaseDetails() {
        DuplicateKeyException ex = new DuplicateKeyException("violates category_unique_lower_name_per_user");
        HttpServletRequest request = mock(HttpServletRequest.class);
        given(request.getRequestURI()).willReturn("/api/categories");

        ResponseEntity<ApiError> response = handler.handleDuplicateKey(ex, request);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
        ApiError body = response.getBody();
        assertThat(body).isNotNull();
        assertThat(body.status()).isEqualTo(HttpStatus.CONFLICT.value());
        assertThat(body.path()).isEqualTo("/api/categories");
        assertThat(body.message()).isEqualTo("A record with these values already exists");
    }

    @Test
    void handleLockingFailureReturnsConflictAskingToRetry() {
        CannotAcquireLockException ex = new CannotAcquireLockException("deadlock detected",
                new SQLException("ERROR: deadlock detected", "40P01"));
        HttpServletRequest request = mock(HttpServletRequest.class);
        given(request.getRequestURI()).willReturn("/api/transfers/1");

        ResponseEntity<ApiError> response = handler.handleLockingFailure(ex, request);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
        ApiError body = response.getBody();
        assertThat(body).isNotNull();
        assertThat(body.path()).isEqualTo("/api/transfers/1");
        assertThat(body.message()).isEqualTo("The data was changed by another request at the same time. Please retry.");
    }

    @Test
    void postgresDeadlockIsTranslatedToLockingFailure() {
        // JdbcTemplate's translator for PostgreSQL maps SQLSTATE 40P01 (deadlock_detected).
        DataAccessException translated = new SQLErrorCodeSQLExceptionTranslator("PostgreSQL")
                .translate("update", "UPDATE account", new SQLException("ERROR: deadlock detected", "40P01"));

        assertThat(translated).isInstanceOf(PessimisticLockingFailureException.class);
    }

    @Test
    void postgresLockTimeoutIsLeftUncategorizedByTheDefaultTranslator() {
        // Why handleUncategorizedSql exists: JdbcTemplate's default translator (no sql-error-codes.xml on the
        // classpath) doesn't map SQLSTATE 55P03 (lock_not_available). DbTimeoutsIT checks it end to end.
        DataAccessException translated = new SQLExceptionSubclassTranslator()
                .translate("select", "SELECT ... FOR UPDATE", lockTimeout());

        // null = no category: JdbcTemplate then throws an UncategorizedSQLException
        assertThat(translated).isNull();
    }

    @Test
    void handleUncategorizedSqlMapsLockTimeoutToConflictAskingToRetry() {
        UncategorizedSQLException ex = new UncategorizedSQLException("select", "SELECT ... FOR UPDATE", lockTimeout());
        HttpServletRequest request = mock(HttpServletRequest.class);
        given(request.getRequestURI()).willReturn("/api/accounts/1");

        ResponseEntity<ApiError> response = handler.handleUncategorizedSql(ex, request);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
        assertThat(response.getBody()).isNotNull();
        assertThat(response.getBody().path()).isEqualTo("/api/accounts/1");
        assertThat(response.getBody().message())
                .isEqualTo("The data was changed by another request at the same time. Please retry.");
    }

    @Test
    void handleUncategorizedSqlMapsOtherSqlStatesToInternalServerError() {
        UncategorizedSQLException ex = new UncategorizedSQLException("select", "SELECT 1",
                new SQLException("ERROR: something else", "XX000"));
        HttpServletRequest request = mock(HttpServletRequest.class);
        given(request.getRequestURL()).willReturn(new StringBuffer("http://localhost/api/x"));
        given(request.getRequestURI()).willReturn("/api/x");

        ResponseEntity<ApiError> response = handler.handleUncategorizedSql(ex, request);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.INTERNAL_SERVER_ERROR);
        assertThat(response.getBody()).isNotNull();
        assertThat(response.getBody().message()).isEqualTo("Unexpected error");
    }

    @ParameterizedTest
    @MethodSource("lockingFailures")
    void handleLockingFailureUnderAuthReturns503SoIosKeepsTheSession(PessimisticLockingFailureException ex) {
        HttpServletRequest request = mock(HttpServletRequest.class);
        given(request.getRequestURI()).willReturn("/api/auth/refresh");

        ResponseEntity<ApiError> response = handler.handleLockingFailure(ex, request);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);
        assertThat(response.getBody()).isNotNull();
        assertThat(response.getBody().message()).isEqualTo("Service temporarily unavailable. Please retry.");
    }

    static Stream<PessimisticLockingFailureException> lockingFailures() {
        return Stream.of(
                new CannotAcquireLockException("lock timeout", lockTimeout()),
                new CannotAcquireLockException("deadlock", new SQLException("ERROR: deadlock detected", "40P01")));
    }

    @Test
    void handleUncategorizedSqlMapsLockTimeoutUnderAuthTo503() {
        UncategorizedSQLException ex = new UncategorizedSQLException("delete", "DELETE FROM refresh_token",
                lockTimeout());
        HttpServletRequest request = mock(HttpServletRequest.class);
        given(request.getRequestURI()).willReturn("/api/auth/refresh");

        ResponseEntity<ApiError> response = handler.handleUncategorizedSql(ex, request);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);
    }

    @Test
    void handleTransactionSystemFailureMapsFailedJdbcRollbackTo503() {
        TransactionSystemException ex = new TransactionSystemException("JDBC rollback failed",
                new SQLException("Connection is closed"));
        ex.initApplicationException(new DataAccessResourceFailureException("I/O error"));
        HttpServletRequest request = mock(HttpServletRequest.class);
        given(request.getRequestURI()).willReturn("/api/accounts/1");

        ResponseEntity<ApiError> response = handler.handleTransactionSystemFailure(ex, request);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);
        assertThat(response.getBody()).isNotNull();
        assertThat(response.getBody().path()).isEqualTo("/api/accounts/1");
        assertThat(response.getBody().message()).isEqualTo("Service temporarily unavailable. Please retry.");
    }

    @Test
    void handleTransactionSystemFailureWithoutSqlCauseReturns500() {
        TransactionSystemException ex = new TransactionSystemException("Transaction timed out");
        HttpServletRequest request = mock(HttpServletRequest.class);
        given(request.getRequestURL()).willReturn(new StringBuffer("http://localhost/api/x"));
        given(request.getRequestURI()).willReturn("/api/x");

        ResponseEntity<ApiError> response = handler.handleTransactionSystemFailure(ex, request);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.INTERNAL_SERVER_ERROR);
    }

    @ParameterizedTest
    @MethodSource("databaseUnavailableExceptions")
    void handleDatabaseUnavailableReturns503AskingToRetry(Exception ex) {
        HttpServletRequest request = mock(HttpServletRequest.class);
        given(request.getRequestURI()).willReturn("/api/auth/refresh");

        ResponseEntity<ApiError> response = handler.handleDatabaseUnavailable(ex, request);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);
        ApiError body = response.getBody();
        assertThat(body).isNotNull();
        assertThat(body.status()).isEqualTo(503);
        assertThat(body.path()).isEqualTo("/api/auth/refresh");
        assertThat(body.message()).isEqualTo("Service temporarily unavailable. Please retry.");
    }

    static Stream<Exception> databaseUnavailableExceptions() {
        SQLException refused = new SQLException("Connection to localhost:5432 refused", "08001");
        return Stream.of(
                new CannotCreateTransactionException("Could not open JDBC Connection for transaction", refused),
                new CannotGetJdbcConnectionException("Failed to obtain JDBC Connection", refused),
                new DataAccessResourceFailureException("An I/O error occurred while sending to the backend"));
    }

    @Test
    void handleQueryTimeoutReturns503AskingToRetry() {
        QueryTimeoutException ex = new QueryTimeoutException(
                "PreparedStatementCallback; SQL [SELECT ...]; ERROR: canceling statement due to statement timeout");
        HttpServletRequest request = mock(HttpServletRequest.class);
        given(request.getRequestURI()).willReturn("/api/transactions");

        ResponseEntity<ApiError> response = handler.handleQueryTimeout(ex, request);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);
        assertThat(response.getBody()).isNotNull();
        assertThat(response.getBody().path()).isEqualTo("/api/transactions");
        assertThat(response.getBody().message()).isEqualTo("Service temporarily unavailable. Please retry.");
    }

    private static SQLException lockTimeout() {
        return new SQLException("ERROR: canceling statement due to lock timeout", "55P03");
    }

    @Test
    void handleDataIntegrityViolationReturnsBadRequestWithoutDatabaseDetails() {
        DataIntegrityViolationException ex =
                new DataIntegrityViolationException("violates foreign key category_parent_id_fkey");
        HttpServletRequest request = mock(HttpServletRequest.class);
        given(request.getRequestURI()).willReturn("/api/categories");

        ResponseEntity<ApiError> response = handler.handleDataIntegrityViolation(ex, request);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        ApiError body = response.getBody();
        assertThat(body).isNotNull();
        assertThat(body.status()).isEqualTo(HttpStatus.BAD_REQUEST.value());
        assertThat(body.path()).isEqualTo("/api/categories");
        assertThat(body.message()).isEqualTo("Invalid data");
    }

    @Test
    void handleRegistrationClosedReturns403WithMessage() {
        HttpServletRequest request = mock(HttpServletRequest.class);

        ResponseEntity<ApiError> response =
                handler.handleRegistrationClosed(new RegistrationClosedException(), request);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
        assertThat(response.getBody()).isNotNull();
        assertThat(response.getBody().message()).isEqualTo("Registration is closed");
    }

    @Test
    void handleTooManyAttemptsReturns429WithRetryAfter() {
        HttpServletRequest request = mock(HttpServletRequest.class);

        ResponseEntity<ApiError> response =
                handler.handleTooManyAttempts(new TooManyAttemptsException(Duration.ofSeconds(90)), request);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.TOO_MANY_REQUESTS);
        assertThat(response.getHeaders().getFirst(HttpHeaders.RETRY_AFTER)).isEqualTo("90");
        assertThat(response.getBody()).isNotNull();
        assertThat(response.getBody().message()).isEqualTo("Too many attempts. Please try again in 2 minutes.");
    }

    @Test
    void handleOtherReturnsInternalServerError() {
        Exception ex = new RuntimeException("boom");
        HttpServletRequest request = mock(HttpServletRequest.class);
        given(request.getRequestURI()).willReturn("/fail");
        given(request.getRequestURL()).willReturn(new StringBuffer("http://localhost/fail"));

        ResponseEntity<ApiError> response = handler.handleOther(ex, request);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.INTERNAL_SERVER_ERROR);
        ApiError body = response.getBody();
        assertThat(body).isNotNull();
        assertThat(body.status()).isEqualTo(HttpStatus.INTERNAL_SERVER_ERROR.value());
        assertThat(body.message()).isEqualTo("Unexpected error");
    }
}

