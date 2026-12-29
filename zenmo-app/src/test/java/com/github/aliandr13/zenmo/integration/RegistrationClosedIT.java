package com.github.aliandr13.zenmo.integration;

import com.github.aliandr13.zenmo.auth.dto.AuthConfigResponse;
import com.github.aliandr13.zenmo.auth.dto.RegisterRequest;
import com.github.aliandr13.zenmo.support.PostgresTestcontainer;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.boot.testcontainers.context.ImportTestcontainers;
import org.springframework.http.MediaType;
import org.springframework.web.client.RestClientResponseException;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * {@code zenmo.registration-enabled=false} (#61).
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = "zenmo.registration-enabled=false")
@ImportTestcontainers(PostgresTestcontainer.class)
class RegistrationClosedIT {

    @LocalServerPort
    private int port;

    @Test
    void registerReturns403() {
        assertThatThrownBy(() -> IntegrationTestRestClient.create().post()
                .uri("http://localhost:" + port + "/api/auth/register")
                .contentType(MediaType.APPLICATION_JSON)
                .body(new RegisterRequest("closed@example.com", "password123"))
                .retrieve()
                .toBodilessEntity())
                .isInstanceOfSatisfying(RestClientResponseException.class, e -> {
                    assertThat(e.getStatusCode().value()).isEqualTo(403);
                    assertThat(e.getResponseBodyAsString()).contains("Registration is closed");
                });
    }

    @Test
    void configIsPublicAndTellsRegistrationIsClosed() {
        AuthConfigResponse config = IntegrationTestRestClient.create().get()
                .uri("http://localhost:" + port + "/api/auth/config")
                .retrieve()
                .body(AuthConfigResponse.class);

        assertThat(config).isEqualTo(new AuthConfigResponse(false, false));
    }
}
