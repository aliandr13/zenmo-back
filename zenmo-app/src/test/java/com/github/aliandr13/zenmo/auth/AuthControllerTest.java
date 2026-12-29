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
import com.github.aliandr13.zenmo.security.JwtProperties;
import java.time.Duration;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseEntity;
import org.springframework.mock.web.MockHttpServletRequest;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

@ExtendWith(MockitoExtension.class)
class AuthControllerTest {

    @Mock
    private AuthService authService;

    @Mock
    private EmailVerificationService verificationService;

    @Mock
    private PasswordResetService passwordResetService;

    @Mock
    private AuthFacade authFacade;

    private AuthController authController;

    @BeforeEach
    void setUp() {
        RefreshTokenCookies cookies = new RefreshTokenCookies(
                new RefreshCookieProperties("zenmo_refresh", "/api/auth", true),
                new JwtProperties("secret", "issuer", 900, 3600));
        authController = new AuthController(authService, verificationService, passwordResetService, authGate(true), authFacade, cookies);
    }

    private static AuthGate authGate(boolean registrationEnabled) {
        return new AuthGate(registrationEnabled, new AuthLimitsProperties(
                10, Duration.ofMinutes(1), 5, Duration.ofMinutes(15), 5, Duration.ofHours(1), 1, Duration.ofMinutes(1),
                3, Duration.ofHours(1), 5, 10, 50,
                new PasswordResetLimits(10, Duration.ofMinutes(1), 3, Duration.ofHours(1), 5, 10, 40)));
    }

    @Test
    void configTellsWhatIsEnabled() {
        assertThat(authController.config().getBody()).isEqualTo(new AuthConfigResponse(true, false));

        given(passwordResetService.isEnabled()).willReturn(true);
        AuthController closed = new AuthController(
                authService, verificationService, passwordResetService, authGate(false), authFacade, null);
        assertThat(closed.config().getBody()).isEqualTo(new AuthConfigResponse(false, true));
    }

    private static String setCookie(ResponseEntity<?> response) {
        return response.getHeaders().getFirst(HttpHeaders.SET_COOKIE);
    }

    @Test
    void registerReturnsTokensOnValidRequest() {
        TokensResponse tokens = new TokensResponse("access-token", "refresh-token");
        given(authService.register(any(RegisterRequest.class))).willReturn(tokens);

        RegisterRequest request = new RegisterRequest("test@example.com", "password123");

        ResponseEntity<TokensResponse> response = authController.register(request, new MockHttpServletRequest());

        assertThat(response.getBody()).isNotNull();
        assertThat(response.getBody().accessToken()).isEqualTo("access-token");
        assertThat(response.getBody().refreshToken()).isEqualTo("refresh-token");
        assertThat(setCookie(response)).startsWith("zenmo_refresh=refresh-token;");
    }

    @Test
    void verifyEmailIsLimitedPerIp() {
        VerifyEmailRequest request = new VerifyEmailRequest("token");

        assertThat(authController.verifyEmail(request, new MockHttpServletRequest()).getStatusCode().value())
                .isEqualTo(204);
        assertThatThrownBy(() -> authController.verifyEmail(request, new MockHttpServletRequest()))
                .isInstanceOf(TooManyAttemptsException.class);

        verify(verificationService).verify("token");
    }

    @Test
    void forgotPasswordIsLimitedPerAddress() {
        ForgotPasswordRequest request = new ForgotPasswordRequest("test@example.com");
        for (int i = 0; i < 3; i++) {
            assertThat(authController.forgotPassword(request, new MockHttpServletRequest()).getStatusCode().value())
                    .isEqualTo(204);
        }

        assertThatThrownBy(() -> authController.forgotPassword(request, new MockHttpServletRequest()))
                .isInstanceOf(TooManyAttemptsException.class);
        verify(passwordResetService, times(3)).requestReset("test@example.com");
    }

    @Test
    void resetPasswordSetsTheNewPassword() {
        ResetPasswordRequest request = new ResetPasswordRequest("token", "new-password");
        given(passwordResetService.reset(request)).willReturn("test@example.com");

        assertThat(authController.resetPassword(request, new MockHttpServletRequest()).getStatusCode().value())
                .isEqualTo(204);

        verify(passwordResetService).reset(request);
    }

    @Test
    void loginReturnsTokensOnValidCredentials() {
        TokensResponse tokens = new TokensResponse("access-token", "refresh-token");
        given(authService.login(any(LoginRequest.class))).willReturn(tokens);

        LoginRequest request = new LoginRequest("test@example.com", "password123");

        ResponseEntity<TokensResponse> response = authController.login(request, new MockHttpServletRequest());

        assertThat(response.getBody()).isNotNull();
        assertThat(response.getBody().accessToken()).isEqualTo("access-token");
        assertThat(response.getBody().refreshToken()).isEqualTo("refresh-token");
    }

    @Test
    void refreshReturnsTokensOnValidRefreshToken() {
        TokensResponse tokens = new TokensResponse("new-access-token", "new-refresh-token");
        given(authService.refresh("refresh")).willReturn(tokens);

        RefreshRequest request = new RefreshRequest("refresh");

        ResponseEntity<TokensResponse> response = authController.refresh(request, null);

        assertThat(response.getBody()).isNotNull();
        assertThat(response.getBody().accessToken()).isEqualTo("new-access-token");
        assertThat(response.getBody().refreshToken()).isEqualTo("new-refresh-token");
        assertThat(setCookie(response)).startsWith("zenmo_refresh=new-refresh-token;");
    }

    @Test
    void refreshPrefersBodyTokenOverCookie() {
        given(authService.refresh("from-body")).willReturn(new TokensResponse("a", "r"));

        authController.refresh(new RefreshRequest("from-body"), "from-cookie");

        verify(authService).refresh("from-body");
    }

    @Test
    void refreshUsesCookieWhenBodyMissingOrBlank() {
        given(authService.refresh("from-cookie")).willReturn(new TokensResponse("a", "r"));

        authController.refresh(null, "from-cookie");
        authController.refresh(new RefreshRequest(" "), "from-cookie");
        authController.refresh(new RefreshRequest(null), "from-cookie");

        verify(authService, times(3)).refresh("from-cookie");
    }

    @Test
    void refreshThrowsWhenNoTokenProvided() {
        assertThatThrownBy(() -> authController.refresh(null, " "))
                .isInstanceOf(InvalidRefreshTokenException.class)
                .hasMessage("Missing refresh token");
        verifyNoInteractions(authService);
    }

    @Test
    void logoutRevokesTokenAndClearsCookie() {
        ResponseEntity<Void> response = authController.logout(null, "from-cookie");

        verify(authService).logout("from-cookie");
        assertThat(response.getStatusCode().value()).isEqualTo(204);
        assertThat(setCookie(response)).startsWith("zenmo_refresh=;").contains("Max-Age=0");
    }

    @Test
    void logoutWithoutTokenStillClearsCookie() {
        ResponseEntity<Void> response = authController.logout(null, null);

        verifyNoInteractions(authService);
        assertThat(response.getStatusCode().value()).isEqualTo(204);
        assertThat(setCookie(response)).contains("Max-Age=0");
    }

    @Test
    void meReturnsCurrentUser() {
        CurrentUser currentUser = new CurrentUser(UUID.randomUUID(), "me@example.com");
        given(authFacade.currentUser()).willReturn(currentUser);

        ResponseEntity<CurrentUser> response = authController.me();

        assertThat(response.getBody()).isNotNull();
        assertThat(response.getBody().email()).isEqualTo("me@example.com");
    }
}


