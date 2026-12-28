package com.github.aliandr13.zenmo.integration;

import com.github.aliandr13.zenmo.auth.dto.LoginRequest;
import com.github.aliandr13.zenmo.auth.dto.RegisterRequest;
import com.github.aliandr13.zenmo.support.PostgresTestcontainer;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.boot.testcontainers.context.ImportTestcontainers;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.client.RestClient;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * The rate limits of login and registration (#61) with the production defaults, except 3 failed logins per email. The
 * test's peer is loopback, so it plays the reverse proxy: every test sends its own client IPs in {@code X-Real-IP}.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
    "zenmo.auth-limits.logins-per-ip=10",
    "zenmo.auth-limits.failed-logins-per-email=3",
    "zenmo.auth-limits.registrations-per-ip=5"
})
@ImportTestcontainers(PostgresTestcontainer.class)
class AuthLimitsIT {

    private static final String PASSWORD = "password123";

    @LocalServerPort
    private int port;

    @Test
    void loginsOverTheLimitPerIpReturn429() {
        for (int i = 0; i < 10; i++) {
            assertThat(login(uniqueEmail(), PASSWORD, "203.0.113.1").getStatusCode().value()).isEqualTo(401);
        }

        assertTooManyAttempts(login(uniqueEmail(), PASSWORD, "203.0.113.1"), 60);
        assertThat(login(uniqueEmail(), PASSWORD, "203.0.113.2").getStatusCode().value()).isEqualTo(401);
    }

    @Test
    void failedLoginsPerEmailReturnTheSame429ForKnownAndUnknownEmails() {
        String known = uniqueEmail();
        assertThat(register(known, "203.0.113.10").getStatusCode().value()).isEqualTo(200);
        String unknown = uniqueEmail();
        for (int i = 0; i < 3; i++) {
            String ip = "203.0.113.2" + i;
            assertThat(login(known, "wrong-password", ip).getStatusCode().value()).isEqualTo(401);
            assertThat(login(unknown, "wrong-password", ip).getStatusCode().value()).isEqualTo(401);
        }

        assertTooManyAttempts(login(known, PASSWORD, "203.0.113.30"), 900);
        assertTooManyAttempts(login(unknown, PASSWORD, "203.0.113.30"), 900);
    }

    @Test
    void registrationsOverTheLimitPerIpReturn429() {
        for (int i = 0; i < 5; i++) {
            assertThat(register(uniqueEmail(), "203.0.113.40").getStatusCode().value()).isEqualTo(200);
        }

        assertTooManyAttempts(register(uniqueEmail(), "203.0.113.40"), 3600);
    }

    private static void assertTooManyAttempts(ResponseEntity<String> response, long maxRetryAfter) {
        assertThat(response.getStatusCode().value()).isEqualTo(429);
        assertThat(Long.parseLong(response.getHeaders().getFirst(HttpHeaders.RETRY_AFTER)))
                .isBetween(1L, maxRetryAfter);
        assertThat(response.getBody()).contains("Too many attempts. Please try again in ");
    }

    private ResponseEntity<String> login(String email, String password, String ip) {
        return post("login", new LoginRequest(email, password), ip);
    }

    private ResponseEntity<String> register(String email, String ip) {
        return post("register", new RegisterRequest(email, PASSWORD), ip);
    }

    private ResponseEntity<String> post(String action, Object body, String ip) {
        RestClient client = IntegrationTestRestClient.create();
        return client.post()
                .uri("http://localhost:" + port + "/api/auth/" + action)
                .header("X-Real-IP", ip)
                .contentType(MediaType.APPLICATION_JSON)
                .body(body)
                .retrieve()
                .onStatus(status -> status.isError(), (request, response) -> { })
                .toEntity(String.class);
    }

    private static String uniqueEmail() {
        return "limits-" + UUID.randomUUID() + "@example.com";
    }
}
