package com.github.aliandr13.zenmo.auth;

import com.github.aliandr13.zenmo.auth.dto.AuthConfigResponse;
import com.github.aliandr13.zenmo.auth.dto.ForgotPasswordRequest;
import com.github.aliandr13.zenmo.auth.dto.LoginRequest;
import com.github.aliandr13.zenmo.auth.dto.RefreshRequest;
import com.github.aliandr13.zenmo.auth.dto.RegisterRequest;
import com.github.aliandr13.zenmo.auth.dto.ResetPasswordRequest;
import com.github.aliandr13.zenmo.auth.dto.TokensResponse;
import com.github.aliandr13.zenmo.auth.dto.VerifyEmailRequest;
import com.github.aliandr13.zenmo.security.AuthFacade;
import com.github.aliandr13.zenmo.security.CurrentUser;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.CookieValue;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * REST controller for auth (config, register, verify email, forgot and reset password, login, refresh,
 * logout, me).
 *
 * <p>Tokens are returned in the JSON body (used by the iOS app). The refresh token is also set as an
 * HttpOnly cookie (used by the web UI, which never stores it in JavaScript-readable storage).
 */
@Slf4j
@RestController
@RequestMapping("/api/auth")
public class AuthController {

    private final AuthService authService;
    private final EmailVerificationService verificationService;
    private final PasswordResetService passwordResetService;
    private final AuthGate authGate;
    private final AuthFacade authFacade;
    private final RefreshTokenCookies refreshCookies;

    /**
     * Constructor.
     */
    public AuthController(AuthService authService, EmailVerificationService verificationService,
                          PasswordResetService passwordResetService, AuthGate authGate, AuthFacade authFacade,
                          RefreshTokenCookies refreshCookies) {
        this.authService = authService;
        this.verificationService = verificationService;
        this.passwordResetService = passwordResetService;
        this.authGate = authGate;
        this.authFacade = authFacade;
        this.refreshCookies = refreshCookies;
    }

    /**
     * Returns the public settings, so the web UI knows at runtime whether to offer registration and
     * password reset.
     */
    @GetMapping("/config")
    public ResponseEntity<AuthConfigResponse> config() {
        return ResponseEntity.ok(new AuthConfigResponse(
                authGate.isRegistrationEnabled(), passwordResetService.isEnabled()));
    }

    /**
     * Registers a new user and returns tokens. 403 when registration is closed, 429 over the limit per client IP.
     */
    @PostMapping("/register")
    public ResponseEntity<TokensResponse> register(
            @Valid @RequestBody RegisterRequest request, HttpServletRequest httpRequest) {
        log.info("Register request: {}", request.email());
        return withRefreshCookie(
                authGate.register(ClientIp.of(httpRequest), () -> authService.register(request)));
    }

    /**
     * Confirms an email address with the token from the link. 400 when the token is invalid, expired or used, 429 over
     * the limit per client IP. Needs no login: the link may be opened on another device.
     */
    @PostMapping("/verify-email")
    public ResponseEntity<Void> verifyEmail(
            @Valid @RequestBody VerifyEmailRequest request, HttpServletRequest httpRequest) {
        authGate.verifyEmail(ClientIp.of(httpRequest), () -> verificationService.verify(request.token()));
        return ResponseEntity.noContent().build();
    }

    /**
     * Emails a password reset link if the address is registered. The answer doesn't tell whether it is: always 204,
     * 409 when the API doesn't send email, 429 over a limit (per address, per client IP or all reset emails).
     */
    @PostMapping("/forgot-password")
    public ResponseEntity<Void> forgotPassword(
            @Valid @RequestBody ForgotPasswordRequest request, HttpServletRequest httpRequest) {
        authGate.requestPasswordReset(request.email(), ClientIp.of(httpRequest),
                () -> passwordResetService.requestReset(request.email()));
        return ResponseEntity.noContent().build();
    }

    /**
     * Sets a new password with the token from the link and ends all sessions of the user. 400 when the token is
     * invalid, expired or used, 429 over the limit per client IP.
     */
    @PostMapping("/reset-password")
    public ResponseEntity<Void> resetPassword(
            @Valid @RequestBody ResetPasswordRequest request, HttpServletRequest httpRequest) {
        authGate.resetPassword(ClientIp.of(httpRequest), () -> passwordResetService.reset(request));
        return ResponseEntity.noContent().build();
    }

    /**
     * Logs in and returns tokens. 429 over the limit per client IP or of failed logins per email.
     */
    @PostMapping("/login")
    public ResponseEntity<TokensResponse> login(
            @Valid @RequestBody LoginRequest request, HttpServletRequest httpRequest) {
        log.info("login request: {}", request.email());
        return withRefreshCookie(
                authGate.login(request.email(), ClientIp.of(httpRequest), () -> authService.login(request)));
    }

    /**
     * Refreshes the access token. The refresh token is taken from the JSON body if present (iOS),
     * otherwise from the HttpOnly cookie (web UI). The refresh token is rotated on every call.
     */
    @PostMapping("/refresh")
    public ResponseEntity<TokensResponse> refresh(
            @RequestBody(required = false) RefreshRequest request,
            @CookieValue(name = "${zenmo.refresh-cookie.name:zenmo_refresh}", required = false) String cookieToken) {
        log.info("Refresh token requested");
        String token = resolveRefreshToken(request, cookieToken);
        if (token == null) {
            throw new InvalidRefreshTokenException("Missing refresh token");
        }
        return withRefreshCookie(authService.refresh(token));
    }

    /**
     * Revokes the refresh token (from body or cookie) and clears the cookie. Always returns 204.
     */
    @PostMapping("/logout")
    public ResponseEntity<Void> logout(
            @RequestBody(required = false) RefreshRequest request,
            @CookieValue(name = "${zenmo.refresh-cookie.name:zenmo_refresh}", required = false) String cookieToken) {
        log.info("Logout requested");
        String token = resolveRefreshToken(request, cookieToken);
        if (token != null) {
            authService.logout(token);
        }
        return ResponseEntity.noContent()
                .header(HttpHeaders.SET_COOKIE, refreshCookies.clear().toString())
                .build();
    }

    /**
     * Returns the current authenticated user.
     */
    @GetMapping("/me")
    public ResponseEntity<CurrentUser> me() {
        CurrentUser currentUser = authFacade.currentUser();
        log.info("Current user: {}", currentUser.userId());
        return ResponseEntity.ok(currentUser);
    }

    private ResponseEntity<TokensResponse> withRefreshCookie(TokensResponse tokens) {
        return ResponseEntity.ok()
                .header(HttpHeaders.SET_COOKIE, refreshCookies.create(tokens.refreshToken()).toString())
                .body(tokens);
    }

    private static String resolveRefreshToken(RefreshRequest request, String cookieToken) {
        if (request != null && request.refreshToken() != null && !request.refreshToken().isBlank()) {
            return request.refreshToken();
        }
        if (cookieToken != null && !cookieToken.isBlank()) {
            return cookieToken;
        }
        return null;
    }
}

