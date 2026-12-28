package com.github.aliandr13.zenmo.security;

import com.github.aliandr13.zenmo.user.AppUser;
import com.github.aliandr13.zenmo.user.AppUserRepository;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.security.core.userdetails.UsernameNotFoundException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.web.cors.CorsConfiguration;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.mock;

class SecurityConfigTest {

    private final JwtAuthenticationFilter jwtFilter = mock(JwtAuthenticationFilter.class);
    private final SecurityConfig securityConfig = new SecurityConfig(jwtFilter, mock(JsonAuthErrorHandler.class));

    @Test
    void userDetailsServiceLoadsUserAndWrapsInUserPrincipal() {
        AppUserRepository repo = mock(AppUserRepository.class);
        UUID userId = UUID.randomUUID();
        AppUser user = new AppUser(userId, "user@example.com", "hashed", Instant.now(), null, null);
        given(repo.findByEmail("user@example.com")).willReturn(Optional.of(user));

        var uds = securityConfig.userDetailsService(repo);
        UserDetails details = uds.loadUserByUsername("user@example.com");

        assertThat(details).isInstanceOf(UserPrincipal.class);
        UserPrincipal principal = (UserPrincipal) details;
        assertThat(principal.userId()).isEqualTo(userId);
        assertThat(principal.email()).isEqualTo("user@example.com");
        assertThat(principal.getPassword()).isEqualTo("hashed");
    }

    @Test
    void userDetailsServiceThrowsWhenUserNotFound() {
        AppUserRepository repo = mock(AppUserRepository.class);
        given(repo.findByEmail("missing@example.com")).willReturn(Optional.empty());

        var uds = securityConfig.userDetailsService(repo);

        assertThatThrownBy(() -> uds.loadUserByUsername("missing@example.com"))
                .isInstanceOf(UsernameNotFoundException.class)
                .hasMessageContaining("User not found");
    }

    @Test
    void corsAllowsOnlyTheConfiguredOrigins() {
        var source = securityConfig.corsConfigurationSource(new CorsProperties(List.of("https://app.example.com")));

        CorsConfiguration cors = source.getCorsConfiguration(new MockHttpServletRequest("GET", "/api/accounts"));

        assertThat(cors).isNotNull();
        assertThat(cors.checkOrigin("https://app.example.com")).isEqualTo("https://app.example.com");
        assertThat(cors.checkOrigin("https://zenmo.fyi")).isNull();
        assertThat(cors.getAllowCredentials()).isTrue();
        assertThat(cors.getAllowedHeaders()).containsExactly("*");
        assertThat(cors.getAllowedMethods())
                .containsExactlyInAnyOrder("GET", "POST", "PUT", "PATCH", "DELETE", "OPTIONS");
    }

    @Test
    void passwordEncoderIsBcrypt() {
        PasswordEncoder encoder = securityConfig.passwordEncoder();
        String encoded = encoder.encode("password");

        assertThat(encoded).isNotBlank();
        assertThat(encoder.matches("password", encoded)).isTrue();
    }
}

