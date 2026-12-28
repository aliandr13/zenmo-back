package com.github.aliandr13.zenmo.integration;

import com.github.aliandr13.zenmo.support.PostgresTestcontainer;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.boot.testcontainers.context.ImportTestcontainers;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseEntity;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * Preflight requests with the production {@code zenmo.cors.allowed-origins} (#62).
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = "zenmo.cors.allowed-origins=https://zenmo.fyi")
@ImportTestcontainers(PostgresTestcontainer.class)
class CorsIT {

    @LocalServerPort
    private int port;

    @Test
    void preflightFromAnAllowedOriginIsAccepted() {
        ResponseEntity<Void> response = preflight("https://zenmo.fyi");

        assertThat(response.getStatusCode().value()).isEqualTo(200);
        assertThat(response.getHeaders().getAccessControlAllowOrigin()).isEqualTo("https://zenmo.fyi");
        assertThat(response.getHeaders().getAccessControlAllowCredentials()).isTrue();
    }

    @Test
    void preflightFromAnotherOriginIsRejected() {
        ResponseEntity<Void> response = preflight("http://localhost:5173");

        assertThat(response.getStatusCode().value()).isEqualTo(403);
        assertThat(response.getHeaders().getAccessControlAllowOrigin()).isNull();
    }

    private ResponseEntity<Void> preflight(String origin) {
        return IntegrationTestRestClient.create().options()
                .uri("http://localhost:" + port + "/api/accounts")
                .header(HttpHeaders.ORIGIN, origin)
                .header(HttpHeaders.ACCESS_CONTROL_REQUEST_METHOD, "GET")
                .retrieve()
                .onStatus(status -> status.isError(), (request, response) -> { })
                .toBodilessEntity();
    }
}
