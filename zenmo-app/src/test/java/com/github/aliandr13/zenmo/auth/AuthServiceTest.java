package com.github.aliandr13.zenmo.auth;

import com.github.aliandr13.zenmo.auth.dto.LoginRequest;
import com.github.aliandr13.zenmo.auth.dto.RegisterRequest;
import com.github.aliandr13.zenmo.auth.dto.TokensResponse;
import com.github.aliandr13.zenmo.common.ConflictException;
import com.github.aliandr13.zenmo.common.NotFoundException;
import com.github.aliandr13.zenmo.common.RequestZoneClock;
import com.github.aliandr13.zenmo.security.JwtProperties;
import com.github.aliandr13.zenmo.security.JwtService;
import com.github.aliandr13.zenmo.user.AppUser;
import com.github.aliandr13.zenmo.user.AppUserRepository;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.Base64;
import java.util.HexFormat;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.willThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

@ExtendWith(MockitoExtension.class)
class AuthServiceTest {

    @Mock
    private AppUserRepository users;

    @Mock
    private RefreshTokenRepository refreshTokens;

    @Mock
    private PasswordEncoder passwordEncoder;

    @Mock
    private AuthenticationManager authenticationManager;

    @Mock
    private JwtService jwtService;

    @Mock
    private JwtProperties jwtProperties;

    @Mock
    private EmailVerificationService verificationService;

    @InjectMocks
    private AuthService authService;

    @Test
    void registerCreatesUserAndIssuesTokensWhenEmailNotTaken() throws Exception {
        // GIVEN
        RegisterRequest request = new RegisterRequest("User@Example.com", "password123");
        given(passwordEncoder.encode("password123")).willReturn("encoded");
        given(jwtService.generateAccessToken(any(UUID.class), any(String.class))).willReturn("access-token");
        given(jwtProperties.refreshTtlSeconds()).willReturn(3600L);

        // WHEN
        Instant before = Instant.now();
        TokensResponse tokens = authService.register(request);

        // THEN
        assertThat(tokens.accessToken()).isEqualTo("access-token");
        assertThat(tokens.refreshToken()).isNotBlank();

        ArgumentCaptor<AppUser> captor = ArgumentCaptor.forClass(AppUser.class);
        verify(users).save(captor.capture());
        AppUser created = captor.getValue();
        assertThat(created.getEmail()).isEqualTo("user@example.com");
        assertThat(created.getPasswordHash()).isEqualTo("encoded");
        assertThat(created.getEmailVerifiedAt()).isNull();
        assertThat(created.getTimeZone()).isNull();
        verify(verificationService).queueForNewUser(created.getId());

        // refresh token: 64 random bytes, base64url; only its SHA-256 hash is stored
        byte[] zeroBytes = new byte[64];
        assertThat(tokens.refreshToken())
                .hasSize(86)
                .isNotEqualTo(Base64.getUrlEncoder().withoutPadding().encodeToString(zeroBytes));
        ArgumentCaptor<RefreshToken> tokenCaptor = ArgumentCaptor.forClass(RefreshToken.class);
        verify(refreshTokens).save(tokenCaptor.capture());
        RefreshToken saved = tokenCaptor.getValue();
        assertThat(saved.getUserId()).isEqualTo(created.getId());
        assertThat(saved.getTokenHash()).isEqualTo(sha256Hex(tokens.refreshToken()));
        assertThat(saved.getRevokedAt()).isNull();
        assertThat(saved.getExpiresAt()).isBetween(before.plusSeconds(3600), Instant.now().plusSeconds(3600));
    }

    private static String sha256Hex(String value) throws Exception {
        byte[] hash = MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8));
        return HexFormat.of().formatHex(hash);
    }

    @Test
    void registerSavesTheTimeZoneOfTheRequest() {
        given(jwtProperties.refreshTtlSeconds()).willReturn(3600L);
        MockHttpServletRequest httpRequest = new MockHttpServletRequest();
        httpRequest.addHeader(RequestZoneClock.HEADER, "America/Chicago");
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(httpRequest));
        try {
            authService.register(new RegisterRequest("user@example.com", "password123"));
        } finally {
            RequestContextHolder.resetRequestAttributes();
        }

        ArgumentCaptor<AppUser> user = ArgumentCaptor.forClass(AppUser.class);
        verify(users).save(user.capture());
        assertThat(user.getValue().getTimeZone()).isEqualTo("America/Chicago");
    }

    @Test
    void registerThrowsWhenEmailAlreadyRegistered() {
        RegisterRequest request = new RegisterRequest("user@example.com", "password123");
        given(passwordEncoder.encode("password123")).willReturn("encoded");
        willThrow(new DuplicateKeyException("dup")).given(users).save(any(AppUser.class));

        assertThatThrownBy(() -> authService.register(request))
                .isInstanceOf(ConflictException.class)
                .hasMessage("Email already registered")
                .hasCauseInstanceOf(DuplicateKeyException.class);

        verifyNoInteractions(jwtService, refreshTokens, verificationService);
    }

    @Test
    void loginAuthenticatesAndIssuesTokensOnValidCredentials() {
        LoginRequest request = new LoginRequest("user@example.com", "password123");
        Authentication auth = new UsernamePasswordAuthenticationToken("user@example.com", "password123");
        given(authenticationManager.authenticate(any(Authentication.class))).willReturn(auth);

        AppUser user = new AppUser(UUID.randomUUID(), "user@example.com", "hashed", Instant.now(), null, null);
        given(users.findByEmailForShare("user@example.com")).willReturn(Optional.of(user));
        given(jwtService.generateAccessToken(user.getId(), user.getEmail())).willReturn("access-token");

        TokensResponse tokens = authService.login(request);

        assertThat(tokens.accessToken()).isEqualTo("access-token");
        assertThat(tokens.refreshToken()).isNotBlank();
    }

    @Test
    void loginThrowsWhenUserNotFound() {
        LoginRequest request = new LoginRequest("missing@example.com", "password123");
        Authentication auth = new UsernamePasswordAuthenticationToken("missing@example.com", "password123");
        given(authenticationManager.authenticate(any(Authentication.class))).willReturn(auth);
        given(users.findByEmailForShare("missing@example.com")).willReturn(Optional.empty());

        assertThatThrownBy(() -> authService.login(request))
                .isInstanceOf(NotFoundException.class)
                .hasMessageContaining("User not found");
    }

    @Test
    void refreshIssuesNewTokensWhenRefreshTokenValid() {
        UUID userId = UUID.randomUUID();
        RefreshToken stored = new RefreshToken(UUID.randomUUID(), userId, "hash", Instant.now().plusSeconds(3600), null, Instant.now());
        given(refreshTokens.findByTokenHash(any(String.class))).willReturn(Optional.of(stored));

        given(refreshTokens.delete(stored)).willReturn(true);
        given(jwtProperties.refreshTtlSeconds()).willReturn(3600L);

        AppUser user = new AppUser(userId, "user@example.com", "hashed", Instant.now(), null, null);
        given(users.findByIdForShare(userId)).willReturn(Optional.of(user));
        given(jwtService.generateAccessToken(userId, "user@example.com")).willReturn("access-token");

        TokensResponse tokens = authService.refresh("raw-refresh-token");

        assertThat(tokens.accessToken()).isEqualTo("access-token");
        assertThat(tokens.refreshToken()).isNotBlank();
        verify(refreshTokens).delete(eq(stored));
    }

    @Test
    void refreshThrowsWhenTheTokenWasUsedOrDeletedMeanwhile() {
        UUID userId = UUID.randomUUID();
        RefreshToken stored = new RefreshToken(UUID.randomUUID(), userId, "hash",
                Instant.now().plusSeconds(3600), null, Instant.now());
        given(refreshTokens.findByTokenHash(any(String.class))).willReturn(Optional.of(stored));
        given(refreshTokens.delete(stored)).willReturn(false);
        given(users.findByIdForShare(userId)).willReturn(Optional.of(
                new AppUser(userId, "user@example.com", "hashed", Instant.now(), null, null)));

        assertThatThrownBy(() -> authService.refresh("raw-refresh-token"))
                .isInstanceOf(InvalidRefreshTokenException.class);
        verify(refreshTokens, never()).save(any());
    }

    @Test
    void loginLocksTheUserBeforeThePasswordCheck() {
        given(users.findByEmailForShare("user@example.com")).willReturn(Optional.of(
                new AppUser(UUID.randomUUID(), "user@example.com", "hashed", Instant.now(), null, null)));
        willThrow(new BadCredentialsException("bad")).given(authenticationManager).authenticate(any());

        assertThatThrownBy(() -> authService.login(new LoginRequest(" User@Example.com", "wrong")))
                .isInstanceOf(BadCredentialsException.class);

        InOrder order = inOrder(users, authenticationManager);
        order.verify(users).findByEmailForShare("user@example.com");
        order.verify(authenticationManager).authenticate(any());
        verifyNoInteractions(refreshTokens);
    }

    @Test
    void refreshThrowsWhenTokenNotFound() {
        given(refreshTokens.findByTokenHash(any(String.class))).willReturn(Optional.empty());

        assertThatThrownBy(() -> authService.refresh("raw-refresh-token"))
                .isInstanceOf(InvalidRefreshTokenException.class)
                .hasMessageContaining("Invalid refresh token");
    }

    @Test
    void refreshThrowsWhenTokenExpired() {
        RefreshToken stored = new RefreshToken(UUID.randomUUID(), UUID.randomUUID(), "hash",
                Instant.now().minusSeconds(1), null, Instant.now().minusSeconds(3600));
        given(refreshTokens.findByTokenHash(any(String.class))).willReturn(Optional.of(stored));

        assertThatThrownBy(() -> authService.refresh("raw-refresh-token"))
                .isInstanceOf(InvalidRefreshTokenException.class)
                .hasMessageContaining("expired or revoked");
        verify(refreshTokens, never()).delete(any());
        verifyNoInteractions(users, jwtService);
    }

    @Test
    void refreshThrowsWhenTokenRevoked() {
        RefreshToken stored = new RefreshToken(UUID.randomUUID(), UUID.randomUUID(), "hash",
                Instant.now().plusSeconds(3600), Instant.now(), Instant.now());
        given(refreshTokens.findByTokenHash(any(String.class))).willReturn(Optional.of(stored));

        assertThatThrownBy(() -> authService.refresh("raw-refresh-token"))
                .isInstanceOf(InvalidRefreshTokenException.class)
                .hasMessageContaining("expired or revoked");
        verify(refreshTokens, never()).delete(any());
    }

    @Test
    void logoutDeletesKnownRefreshToken() {
        RefreshToken stored = new RefreshToken(UUID.randomUUID(), UUID.randomUUID(), "hash",
                Instant.now().plusSeconds(3600), null, Instant.now());
        ArgumentCaptor<String> hash = ArgumentCaptor.forClass(String.class);
        given(refreshTokens.findByTokenHash(hash.capture())).willReturn(Optional.of(stored));

        authService.logout("raw-refresh-token");

        verify(refreshTokens).delete(eq(stored));
        assertThat(hash.getValue()).hasSize(64).isNotEqualTo("raw-refresh-token");
    }

    @Test
    void logoutIgnoresUnknownRefreshToken() {
        given(refreshTokens.findByTokenHash(any(String.class))).willReturn(Optional.empty());

        authService.logout("unknown");

        verify(refreshTokens, never()).delete(any());
    }
}

