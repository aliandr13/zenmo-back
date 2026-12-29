package com.github.aliandr13.zenmo.integration;

import com.github.aliandr13.zenmo.auth.EmailTokenRepository;
import com.github.aliandr13.zenmo.auth.dto.EmailSettingsResponse;
import com.github.aliandr13.zenmo.auth.dto.RegisterRequest;
import com.github.aliandr13.zenmo.auth.dto.TokensResponse;
import com.github.aliandr13.zenmo.auth.dto.VerifyEmailRequest;
import com.github.aliandr13.zenmo.email.EmailType;
import com.github.aliandr13.zenmo.email.EmailWorker;
import com.github.aliandr13.zenmo.support.MailpitTestcontainer;
import com.github.aliandr13.zenmo.support.PostgresTestcontainer;
import com.github.aliandr13.zenmo.utils.TokenUtils;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.boot.testcontainers.context.ImportTestcontainers;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.web.client.RestClient;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * Registration confirmation (#77) from the registration through the email to the confirmed address. The tests run the
 * email worker themselves.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {"zenmo.mail.enabled=true", "zenmo.mail.poll-interval=1h"})
@ImportTestcontainers(PostgresTestcontainer.class)
class EmailVerificationIT {

    private static final Pattern LINK = Pattern.compile("https://web\\.example\\.com/confirm-email#token=(\\S+)");

    private final String email = "verify-" + UUID.randomUUID() + "@example.com";

    @LocalServerPort
    private int port;

    @Autowired
    private EmailWorker worker;

    @Autowired
    private EmailTokenRepository tokens;

    @Autowired
    private JdbcTemplate jdbc;

    @DynamicPropertySource
    static void mailServer(DynamicPropertyRegistry registry) {
        MailpitTestcontainer.register(registry);
    }

    @AfterEach
    void deleteUser() {
        jdbc.update("DELETE FROM app_user WHERE email = ?", email);
    }

    @Test
    void linkFromTheEmailConfirmsTheAddressOnce() {
        String accessToken = register();
        assertThat(settings(accessToken)).isEqualTo(new EmailSettingsResponse(email, false, true));
        String token = receiveLink();

        assertThat(verify(token)).isEqualTo(204);

        assertThat(settings(accessToken)).isEqualTo(new EmailSettingsResponse(email, true, true));
        assertThat(verify(token)).as("used").isEqualTo(400);
        assertThat(jdbc.queryForObject("SELECT time_zone FROM app_user WHERE email = ?", String.class, email))
                .isEqualTo("America/Chicago");
    }

    @Test
    void olderLinkWorksAfterAResendAndInvalidatesTheOthers() {
        String accessToken = register();
        String first = receiveLink();
        assertThat(resend(accessToken)).isEqualTo(204);
        String second = receiveLink();
        assertThat(second).isNotEqualTo(first);

        assertThat(verify(first)).isEqualTo(204);

        assertThat(verify(second)).isEqualTo(400);
        assertThat(resend(accessToken)).as("already confirmed").isEqualTo(204);
        worker.sendDueEmails();
        assertThat(emailCount()).isEqualTo(2);
    }

    @Test
    void emailStillQueuedWhenTheUserConfirmsIsNotSent() {
        String accessToken = register();
        String token = receiveLink();
        assertThat(resend(accessToken)).isEqualTo(204);

        assertThat(verify(token)).isEqualTo(204);
        worker.sendDueEmails();

        assertThat(emailCount()).isEqualTo(1);
        assertThat(tokenCount(userId())).isZero();
        assertThat(jdbc.queryForList("SELECT status FROM email_outbox WHERE user_id = ? ORDER BY created_at",
                String.class, userId())).containsExactly("SENT", "SKIPPED");
    }

    @Test
    void expiredAndUnknownTokensAreRejected() {
        register();
        UUID userId = userId();
        Instant now = Instant.now();
        tokens.save(userId, EmailType.VERIFY_EMAIL, TokenUtils.hash("expired-" + userId), now.minusSeconds(1), now.minusSeconds(60));

        assertThat(verify("expired-" + userId)).isEqualTo(400);
        assertThat(verify("unknown")).isEqualTo(400);
        assertThat(verify(" ")).isEqualTo(400);

        tokens.deleteExpired(userId, now);
        assertThat(tokenCount(userId)).isZero();
    }

    @Test
    void parallelRequestsWithOneTokenConfirmOnce() throws Exception {
        register();
        String token = receiveLink();

        assertThat(inParallel(() -> verify(token), () -> verify(token))).containsExactlyInAnyOrder(204, 400);
    }

    @Test
    void parallelRequestsWithTwoLinksDoNotDeadlock() throws Exception {
        register();
        UUID userId = userId();
        for (int i = 0; i < 10; i++) {
            String first = "first-" + i + userId;
            String second = "second-" + i + userId;
            Instant now = Instant.now();
            tokens.save(userId, EmailType.VERIFY_EMAIL, TokenUtils.hash(first), now.plusSeconds(60), now);
            tokens.save(userId, EmailType.VERIFY_EMAIL, TokenUtils.hash(second), now.plusSeconds(60), now);

            // One after the other: the second finds its token deleted. Never a 503 (deadlock).
            assertThat(inParallel(() -> verify(first), () -> verify(second))).containsExactlyInAnyOrder(204, 400);
        }
    }

    @Test
    void takenEmailGetsNoSecondEmail() {
        register();
        receiveLink();

        assertThat(status("/api/auth/register", new RegisterRequest(email, "password123"), null)).isEqualTo(409);

        worker.sendDueEmails();
        assertThat(emailCount()).isEqualTo(1);
    }

    @Test
    void linksPerUserAreLimited() {
        String accessToken = register();
        for (int i = 0; i < 3; i++) {
            assertThat(resend(accessToken)).isEqualTo(204);
        }

        assertThat(resend(accessToken)).isEqualTo(429);
    }

    @Test
    void confirmationEmailsOfAllUsersAreLimitedPerDay() {
        String accessToken = register();
        // With the one from the registration: 50 in the last 24 h.
        jdbc.update("INSERT INTO email_outbox (user_id, type, status, sent_at) "
                + "SELECT ?, 'VERIFY_EMAIL', 'SENT', now() FROM generate_series(1, 49)", userId());

        assertThat(resend(accessToken)).isEqualTo(429);
        String other = "verify-other-" + UUID.randomUUID() + "@example.com";
        try {
            assertThat(status("/api/auth/register", new RegisterRequest(other, "password123"), null)).isEqualTo(200);
            assertThat(jdbc.queryForObject("SELECT count(*) FROM email_outbox o JOIN app_user u ON u.id = o.user_id "
                    + "WHERE u.email = ?", Integer.class, other)).as("registered without an email").isZero();
        } finally {
            jdbc.update("DELETE FROM app_user WHERE email = ?", other);
        }

        jdbc.update("UPDATE email_outbox SET created_at = now() - INTERVAL '25 hours' WHERE user_id = ? "
                + "AND status = 'SENT'", userId());
        assertThat(resend(accessToken)).isEqualTo(204);
    }

    @Test
    void emailSettingsNeedALogin() {
        assertThat(resend("invalid")).isEqualTo(401);
    }

    private String register() {
        return client().post().uri("/api/auth/register")
                .header("X-Time-Zone", "America/Chicago")
                .contentType(MediaType.APPLICATION_JSON)
                .body(new RegisterRequest(email, "password123"))
                .retrieve()
                .body(TokensResponse.class)
                .accessToken();
    }

    /** Sends the queued emails and returns the token in the newest one. */
    private String receiveLink() {
        worker.sendDueEmails();
        Matcher matcher = LINK.matcher(MailpitTestcontainer.newestText(email));
        assertThat(matcher.find()).isTrue();
        return matcher.group(1);
    }

    private EmailSettingsResponse settings(String accessToken) {
        return client().get().uri("/api/email-settings")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + accessToken)
                .retrieve()
                .body(EmailSettingsResponse.class);
    }

    private int verify(String token) {
        return status("/api/auth/verify-email", new VerifyEmailRequest(token), null);
    }

    private int resend(String accessToken) {
        return status("/api/email-settings/verification", null, accessToken);
    }

    private int status(String path, Object body, String accessToken) {
        RestClient.RequestBodySpec request = client().post().uri(path);
        if (accessToken != null) {
            request.header(HttpHeaders.AUTHORIZATION, "Bearer " + accessToken);
        }
        if (body != null) {
            request.contentType(MediaType.APPLICATION_JSON).body(body);
        }
        ResponseEntity<Void> response = request.retrieve()
                .onStatus(status -> status.isError(), (req, res) -> { })
                .toBodilessEntity();
        return response.getStatusCode().value();
    }

    private static List<Integer> inParallel(Callable<Integer> first, Callable<Integer> second) throws Exception {
        try (var executor = Executors.newFixedThreadPool(2)) {
            Future<Integer> one = executor.submit(first);
            Future<Integer> two = executor.submit(second);
            return List.of(one.get(), two.get());
        }
    }

    private RestClient client() {
        return IntegrationTestRestClient.create().mutate().baseUrl("http://localhost:" + port).build();
    }

    private int emailCount() {
        return MailpitTestcontainer.received(email).get("messages_count").asInt();
    }

    private UUID userId() {
        return jdbc.queryForObject("SELECT id FROM app_user WHERE email = ?", UUID.class, email);
    }

    private int tokenCount(UUID userId) {
        return jdbc.queryForObject("SELECT count(*) FROM email_token WHERE user_id = ?",
                Integer.class, userId);
    }
}
