package com.github.aliandr13.zenmo.common;

import com.github.aliandr13.zenmo.auth.InvalidRefreshTokenException;
import com.github.aliandr13.zenmo.auth.RegistrationClosedException;
import com.github.aliandr13.zenmo.auth.TooManyAttemptsException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.ConstraintViolationException;
import java.sql.SQLException;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import lombok.extern.slf4j.Slf4j;
import org.springframework.core.NestedExceptionUtils;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.dao.PessimisticLockingFailureException;
import org.springframework.dao.QueryTimeoutException;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.UncategorizedSQLException;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.AuthenticationCredentialsNotFoundException;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.core.userdetails.UsernameNotFoundException;
import org.springframework.transaction.CannotCreateTransactionException;
import org.springframework.transaction.TransactionSystemException;
import org.springframework.validation.FieldError;
import org.springframework.web.HttpRequestMethodNotSupportedException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

/**
 * Maps exceptions to API error responses.
 */
@Slf4j
@RestControllerAdvice
public class ApiExceptionHandler {

    /** PostgreSQL {@code lock_not_available}: a {@code lock_timeout} expired. */
    private static final String LOCK_NOT_AVAILABLE = "55P03";

    private static final String AUTH_PATH = "/api/auth/";

    /**
     * Handles validation errors.
     */
    @ExceptionHandler(MethodArgumentNotValidException.class)
    public ResponseEntity<ApiError> handleValidation(
            MethodArgumentNotValidException ex, HttpServletRequest request) {
        Map<String, String> fieldErrors = new LinkedHashMap<>();
        for (FieldError fe : ex.getBindingResult().getFieldErrors()) {
            fieldErrors.put(fe.getField(), fe.getDefaultMessage());
        }
        return error(HttpStatus.BAD_REQUEST, "Validation failed", request.getRequestURI(), fieldErrors);
    }

    /**
     * Handles constraint violations.
     */
    @ExceptionHandler(ConstraintViolationException.class)
    public ResponseEntity<ApiError> handleConstraint(
            ConstraintViolationException ex, HttpServletRequest request) {
        return error(HttpStatus.BAD_REQUEST, ex.getMessage(), request.getRequestURI(), null);
    }

    /**
     * Handles missing authentication.
     */
    @ExceptionHandler(AuthenticationCredentialsNotFoundException.class)
    public ResponseEntity<ApiError> handleAuthenticationCredentialsNotFound(
            AuthenticationCredentialsNotFoundException ex, HttpServletRequest request) {
        return error(HttpStatus.UNAUTHORIZED, "Unauthorized", request.getRequestURI(), null);
    }

    /**
     * Handles failed username/password authentication (wrong password or unknown user).
     */
    @ExceptionHandler(BadCredentialsException.class)
    public ResponseEntity<ApiError> handleBadCredentials(
            BadCredentialsException ex, HttpServletRequest request) {
        return error(HttpStatus.UNAUTHORIZED, "Invalid credentials", request.getRequestURI(), null);
    }

    /**
     * Handles missing, unknown, expired or revoked refresh tokens.
     */
    @ExceptionHandler(InvalidRefreshTokenException.class)
    public ResponseEntity<ApiError> handleInvalidRefreshToken(
            InvalidRefreshTokenException ex, HttpServletRequest request) {
        return error(HttpStatus.UNAUTHORIZED, ex.getMessage(), request.getRequestURI(), null);
    }

    /**
     * Handles a registration while registration is turned off.
     */
    @ExceptionHandler(RegistrationClosedException.class)
    public ResponseEntity<ApiError> handleRegistrationClosed(
            RegistrationClosedException ex, HttpServletRequest request) {
        return error(HttpStatus.FORBIDDEN, ex.getMessage(), request.getRequestURI(), null);
    }

    /**
     * Handles a login or registration over its rate limit: 429 with {@code Retry-After} in seconds.
     */
    @ExceptionHandler(TooManyAttemptsException.class)
    public ResponseEntity<ApiError> handleTooManyAttempts(
            TooManyAttemptsException ex, HttpServletRequest request) {
        ResponseEntity<ApiError> response = error(HttpStatus.TOO_MANY_REQUESTS, ex.getMessage(),
                request.getRequestURI(), null);
        return ResponseEntity.status(response.getStatusCode())
                .header(HttpHeaders.RETRY_AFTER, String.valueOf(ex.getRetryAfterSeconds()))
                .body(response.getBody());
    }

    /**
     * Handles missing user when not wrapped as {@link BadCredentialsException}.
     */
    @ExceptionHandler(UsernameNotFoundException.class)
    public ResponseEntity<ApiError> handleUsernameNotFound(
            UsernameNotFoundException ex, HttpServletRequest request) {
        return error(HttpStatus.UNAUTHORIZED, "Invalid credentials", request.getRequestURI(), null);
    }

    /**
     * Handles access denied.
     */
    @ExceptionHandler(AccessDeniedException.class)
    public ResponseEntity<ApiError> handleAccessDenied(
            AccessDeniedException ex, HttpServletRequest request) {
        return error(HttpStatus.FORBIDDEN, "Forbidden", request.getRequestURI(), null);
    }

    /**
     * Handles not found.
     */
    @ExceptionHandler(NotFoundException.class)
    public ResponseEntity<ApiError> handleNotFound(
            NotFoundException ex, HttpServletRequest request) {
        return error(HttpStatus.NOT_FOUND, ex.getMessage(), request.getRequestURI(), null);
    }

    /**
     * Handles illegal argument.
     */
    @ExceptionHandler(IllegalArgumentException.class)
    public ResponseEntity<ApiError> handleIllegalArgument(
            IllegalArgumentException ex, HttpServletRequest request) {
        return error(HttpStatus.BAD_REQUEST, ex.getMessage(), request.getRequestURI(), null);
    }

    /**
     * Handles a unique constraint violation that a service mapped to a user-facing message.
     */
    @ExceptionHandler(ConflictException.class)
    public ResponseEntity<ApiError> handleConflict(ConflictException ex, HttpServletRequest request) {
        return error(HttpStatus.CONFLICT, ex.getMessage(), request.getRequestURI(), null);
    }

    /**
     * Fallback for unique constraint violations no service mapped to a specific message. The database
     * message is logged, not returned, so SQL and constraint names are not exposed.
     */
    @ExceptionHandler(DuplicateKeyException.class)
    public ResponseEntity<ApiError> handleDuplicateKey(
            DuplicateKeyException ex, HttpServletRequest request) {
        log.warn("Duplicate key at {}: {}", request.getRequestURI(), ex.getMostSpecificCause().getMessage());
        return error(HttpStatus.CONFLICT, "A record with these values already exists", request.getRequestURI(), null);
    }

    /**
     * Handles other database integrity violations (foreign key, check constraint, value too long). The database
     * message is logged, not returned.
     */
    @ExceptionHandler(DataIntegrityViolationException.class)
    public ResponseEntity<ApiError> handleDataIntegrityViolation(
            DataIntegrityViolationException ex, HttpServletRequest request) {
        log.warn("Data integrity violation at {}: {}", request.getRequestURI(),
                ex.getMostSpecificCause().getMessage());
        return error(HttpStatus.BAD_REQUEST, "Invalid data", request.getRequestURI(), null);
    }

    /**
     * Handles a transaction the database aborted because of a lock conflict with a concurrent request: a deadlock
     * (e.g. deleting an account while one of its transfers is changed), a lock timeout or a serialization failure.
     * Nothing was saved, and the same request normally succeeds when retried. Under {@code /api/auth/} it is a 503,
     * not a 409: iOS treats a 4xx from {@code /api/auth/refresh} as a rejected token and logs the user out.
     */
    @ExceptionHandler(PessimisticLockingFailureException.class)
    public ResponseEntity<ApiError> handleLockingFailure(
            PessimisticLockingFailureException ex, HttpServletRequest request) {
        log.warn("Lock conflict at {}: {}", request.getRequestURI(), ex.getMostSpecificCause().getMessage());
        if (request.getRequestURI().startsWith(AUTH_PATH)) {
            return serviceUnavailable(request);
        }
        return error(HttpStatus.CONFLICT, "The data was changed by another request at the same time. Please retry.",
                request.getRequestURI(), null);
    }

    /**
     * Handles a lock timeout ({@code lock_timeout}, SQLState {@code 55P03}) like {@link #handleLockingFailure}: 409,
     * retry. {@code JdbcTemplate}'s default translator ({@code SQLExceptionSubclassTranslator}) leaves that state
     * uncategorized. Any other uncategorized SQL error is a 500.
     */
    @ExceptionHandler(UncategorizedSQLException.class)
    public ResponseEntity<ApiError> handleUncategorizedSql(
            UncategorizedSQLException ex, HttpServletRequest request) {
        SQLException sqlException = ex.getSQLException();
        if (sqlException != null && LOCK_NOT_AVAILABLE.equals(sqlException.getSQLState())) {
            return handleLockingFailure(new PessimisticLockingFailureException(ex.getMessage(), ex), request);
        }
        return handleOther(ex, request);
    }

    /**
     * Handles a database that can't be reached or doesn't answer in time: no connection within Hikari's
     * {@code connection-timeout} ({@link CannotCreateTransactionException} when a {@code @Transactional} method starts,
     * {@code CannotGetJdbcConnectionException} otherwise), or a lost connection or socket timeout. 503, so clients
     * say "try again later" (iOS: Retry; web: the API's message, or {@code /unavailable} from the router guard).
     */
    @ExceptionHandler({CannotCreateTransactionException.class, DataAccessResourceFailureException.class})
    public ResponseEntity<ApiError> handleDatabaseUnavailable(Exception ex, HttpServletRequest request) {
        log.warn("Database unavailable at {}: {}", request.getRequestURI(),
                NestedExceptionUtils.getMostSpecificCause(ex).getMessage());
        return serviceUnavailable(request);
    }

    /**
     * Handles a query cancelled by {@code statement_timeout}: a 503 for the client like
     * {@link #handleDatabaseUnavailable}, but logged as an error with the SQL (in the message) and the stack trace,
     * since a slow query is usually slow every time and is a bug to fix, not an outage.
     */
    @ExceptionHandler(QueryTimeoutException.class)
    public ResponseEntity<ApiError> handleQueryTimeout(QueryTimeoutException ex, HttpServletRequest request) {
        log.error("Query timed out at {}: {}", request.getRequestURI(), ex.getMessage(), ex);
        return serviceUnavailable(request);
    }

    /**
     * Handles a JDBC commit or rollback that failed with an error the translator couldn't categorize: in practice the
     * connection broke during the transaction (socket timeout, Postgres restarted), and the rollback on it then failed
     * with Hikari's "Connection is closed" (no SQLState), replacing the original error. 503 like
     * {@link #handleDatabaseUnavailable}. Other transaction failures are a 500.
     */
    @ExceptionHandler(TransactionSystemException.class)
    public ResponseEntity<ApiError> handleTransactionSystemFailure(
            TransactionSystemException ex, HttpServletRequest request) {
        if (!(ex.getCause() instanceof SQLException)) {
            return handleOther(ex, request);
        }
        Throwable original = ex.getApplicationException();
        log.warn("Database connection lost at {}: {} (original error: {})", request.getRequestURI(),
                ex.getMostSpecificCause().getMessage(), original == null ? "none" : original.getMessage());
        return serviceUnavailable(request);
    }

    /**
     * Handles a request with an HTTP method the endpoint doesn't support (e.g. {@code PUT} on an account, which is
     * updated with {@code PATCH}): 405 with an {@code Allow} header instead of a 500.
     */
    @ExceptionHandler(HttpRequestMethodNotSupportedException.class)
    public ResponseEntity<ApiError> handleMethodNotSupported(
            HttpRequestMethodNotSupportedException ex, HttpServletRequest request) {
        log.warn("Method {} not supported at {}", ex.getMethod(), request.getRequestURI());
        ResponseEntity<ApiError> response = error(HttpStatus.METHOD_NOT_ALLOWED, ex.getMessage(),
                request.getRequestURI(), null);
        return ResponseEntity.status(response.getStatusCode())
                .headers(ex.getHeaders())
                .body(response.getBody());
    }

    /**
     * Handles all other exceptions.
     */
    @ExceptionHandler(Exception.class)
    public ResponseEntity<ApiError> handleOther(Exception ex, HttpServletRequest request) {
        log.error("Unexpected error: {} at {}", ex.getMessage(), request.getRequestURL(), ex);
        return error(
                HttpStatus.INTERNAL_SERVER_ERROR, "Unexpected error", request.getRequestURI(), null);
    }

    private ResponseEntity<ApiError> serviceUnavailable(HttpServletRequest request) {
        return error(HttpStatus.SERVICE_UNAVAILABLE, "Service temporarily unavailable. Please retry.",
                request.getRequestURI(), null);
    }

    private ResponseEntity<ApiError> error(
            HttpStatus status, String message, String path, Map<String, String> fieldErrors) {
        ApiError body = new ApiError(
                Instant.now(), status.value(), status.getReasonPhrase(), message, path, fieldErrors);
        return ResponseEntity.status(status).body(body);
    }
}

