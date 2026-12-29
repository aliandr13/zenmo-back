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
import com.github.aliandr13.zenmo.utils.StringUtils;
import com.github.aliandr13.zenmo.utils.TokenUtils;
import java.time.Instant;
import java.time.ZoneId;
import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Service for registration, login, refresh tokens and JWT issuance.
 */
@Service
@RequiredArgsConstructor
public class AuthService {

    private static final int REFRESH_TOKEN_BYTES = 64;

    private final AppUserRepository users;
    private final RefreshTokenRepository refreshTokens;
    private final PasswordEncoder passwordEncoder;
    private final AuthenticationManager authenticationManager;
    private final JwtService jwtService;
    private final JwtProperties jwtProperties;
    private final EmailVerificationService verificationService;

    /**
     * Registers a new user, queues the email with the confirmation link and returns tokens. The user can use the app
     * without confirming the address.
     */
    @Transactional
    public TokensResponse register(RegisterRequest request) {
        AppUser user = new AppUser(UUID.randomUUID(), StringUtils.normalize(request.email()),
                passwordEncoder.encode(request.password()), Instant.now(), null,
                RequestZoneClock.requestZone().map(ZoneId::getId).orElse(null));
        try {
            users.save(user);
        } catch (DuplicateKeyException e) {
            throw new ConflictException("Email already registered", e);
        }
        verificationService.queueForNewUser(user.getId());

        return issueTokens(user);
    }

    /**
     * Authenticates and returns tokens. The user is locked before the password check, so a parallel password reset
     * either makes the old password fail here or runs afterwards and deletes the new session.
     */
    @Transactional
    public TokensResponse login(LoginRequest request) {
        String email = StringUtils.normalize(request.email());
        Optional<AppUser> user = users.findByEmailForShare(email);
        authenticationManager.authenticate(new UsernamePasswordAuthenticationToken(email, request.password()));
        return issueTokens(user.orElseThrow(() -> new NotFoundException("User not found")));
    }

    /**
     * Issues new tokens using a valid refresh token.
     */
    @Transactional
    public TokensResponse refresh(String refreshToken) {
        String hash = TokenUtils.hash(refreshToken);
        RefreshToken stored = refreshTokens.findByTokenHash(hash)
                .orElseThrow(() -> new InvalidRefreshTokenException("Invalid refresh token"));

        if (stored.isRevoked() || stored.getExpiresAt().isBefore(Instant.now())) {
            throw new InvalidRefreshTokenException("Refresh token expired or revoked");
        }

        AppUser user = users.findByIdForShare(stored.getUserId())
                .orElseThrow(() -> new NotFoundException("User not found"));
        // Read again now that the user is locked: a password reset may have deleted the token while this waited
        if (refreshTokens.findByTokenHash(hash).isEmpty()) {
            throw new InvalidRefreshTokenException("Refresh token expired or revoked");
        }

        // Rotate token: delete old and issue new
        refreshTokens.delete(stored);
        return issueTokens(user);
    }

    /**
     * Revokes the given refresh token. Unknown tokens are ignored, so logout always succeeds.
     */
    @Transactional
    public void logout(String refreshToken) {
        refreshTokens.findByTokenHash(TokenUtils.hash(refreshToken)).ifPresent(refreshTokens::delete);
    }

    private TokensResponse issueTokens(AppUser user) {
        String access = jwtService.generateAccessToken(user.getId(), user.getEmail());
        String refresh = createRefreshToken(user.getId());
        return new TokensResponse(access, refresh);
    }

    private String createRefreshToken(UUID userId) {
        String token = TokenUtils.randomToken(REFRESH_TOKEN_BYTES);

        String hash = TokenUtils.hash(token);
        Instant now = Instant.now();
        Instant exp = now.plusSeconds(jwtProperties.refreshTtlSeconds());

        RefreshToken entity = new RefreshToken(UUID.randomUUID(), userId, hash, exp, null, now);
        refreshTokens.save(entity);
        return token;
    }
}
