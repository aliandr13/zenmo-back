package com.github.aliandr13.zenmo.integration;

import com.github.aliandr13.zenmo.auth.PasswordResetService;
import com.github.aliandr13.zenmo.auth.EmailTokenRepository;
import com.github.aliandr13.zenmo.auth.dto.AuthConfigResponse;
import com.github.aliandr13.zenmo.auth.dto.ForgotPasswordRequest;
import com.github.aliandr13.zenmo.auth.dto.LoginRequest;
import com.github.aliandr13.zenmo.auth.dto.RefreshRequest;
import com.github.aliandr13.zenmo.auth.dto.RegisterRequest;
import com.github.aliandr13.zenmo.auth.dto.ResetPasswordRequest;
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
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.boot.testcontainers.context.ImportTestcontainers;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.client.RestClient;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * Password reset (#65) from the request through the email to the new password. The tests run the email worker
 * themselves.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {"zenmo.mail.enabled=true", "zenmo.mail.poll-interval=1h"})
@ImportTestcontainers(PostgresTestcontainer.class)
class PasswordResetIT {

    private static final Pattern LINK = Pattern.compile("https://web\\.example\\.com/reset-password#token=(\\S+)");
    private static final String OLD = "old-password";
    private static final String NEW = "new-password";

    private final String email = "reset-" + UUID.randomUUID() + "@example.com";
    private String refreshToken;

    @LocalServerPort
    private int port;

    @Autowired
    private EmailWorker worker;

    @Autowired
    private PasswordResetService service;

    @Autowired
    private EmailTokenRepository tokens;

    @Autowired
    private TransactionTemplate transaction;

    @Autowired
    private JdbcTemplate jdbc;

    @DynamicPropertySource
    static void mailServer(DynamicPropertyRegistry registry) {
        MailpitTestcontainer.register(registry);
    }

    @BeforeEach
    void register() {
        refreshToken = client().post().uri("/api/auth/register")
                .contentType(MediaType.APPLICATION_JSON)
                .body(new RegisterRequest(email, OLD))
                .retrieve()
                .body(TokensResponse.class)
                .refreshToken();
    }

    @AfterEach
    void deleteUser() {
        jdbc.update("DELETE FROM app_user WHERE email = ?", email);
    }

    @Test
    void linkFromTheEmailSetsANewPasswordOnceAndEndsTheSessions() {
        worker.sendDueEmails(); // the confirmation email
        for (int i = 0; i < 5; i++) {
            assertThat(login("wrong-password")).isEqualTo(401);
        }
        assertThat(login(OLD)).as("too many wrong passwords").isEqualTo(429);
        String token = receiveLink();

        assertThat(reset(token, "short")).isEqualTo(400);
        assertThat(reset(token, "ж".repeat(37))).as("74 bytes").isEqualTo(400);
        assertThat(reset(token, NEW)).isEqualTo(204);

        assertThat(refresh()).as("old session").isEqualTo(401);
        assertThat(login(OLD)).isEqualTo(401);
        assertThat(login(NEW)).isEqualTo(200);
        assertThat(reset(token, "another-password")).as("used").isEqualTo(400);
        assertThat(jdbc.queryForObject("SELECT email_verified_at IS NOT NULL FROM app_user WHERE email = ?",
                Boolean.class, email)).as("address confirmed").isTrue();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM email_token WHERE user_id = ?",
                Integer.class, userId())).isZero();
    }

    @Test
    void usingOneLinkInvalidatesTheOthers() {
        String first = receiveLink();
        String second = receiveLink();
        assertThat(second).isNotEqualTo(first);

        String longest = "ж".repeat(36);
        assertThat(reset(first, longest)).as("72 bytes").isEqualTo(204);

        assertThat(reset(second, "another-password")).isEqualTo(400);
        assertThat(login(longest)).isEqualTo(200);
    }

    @Test
    void emailStillQueuedWhenThePasswordIsResetIsNotSent() {
        String token = receiveLink();
        assertThat(forgot(email)).isEqualTo(204);

        assertThat(reset(token, NEW)).isEqualTo(204);
        worker.sendDueEmails();

        assertThat(resetEmailStatuses()).containsExactlyInAnyOrder("SENT", "SKIPPED");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM email_token WHERE user_id = ?",
                Integer.class, userId())).as("no new link").isZero();
    }

    @Test
    void unknownAddressGetsTheSameAnswerAndNoEmail() {
        String unknown = "unknown-" + UUID.randomUUID() + "@example.com";

        for (int i = 0; i < 3; i++) {
            assertThat(forgot(unknown)).isEqualTo(204);
            assertThat(forgot(email)).isEqualTo(204);
        }
        assertThat(forgot(unknown)).isEqualTo(429);
        assertThat(forgot(email)).isEqualTo(429);

        worker.sendDueEmails();
        assertThat(MailpitTestcontainer.received(unknown).get("messages_count").asInt()).isZero();
        assertThat(resetEmailStatuses()).containsExactly("SENT", "SENT", "SENT");
    }

    @Test
    void linksOnlyWorkForTheirOwnPurpose() {
        String resetToken = saveToken("reset");
        String confirmation = "confirm" + email;
        Instant now = Instant.now();
        tokens.save(userId(), EmailType.VERIFY_EMAIL, TokenUtils.hash(confirmation), now.plusSeconds(60), now);

        assertThat(reset(confirmation, NEW)).as("confirmation link").isEqualTo(400);
        assertThat(verifyEmail(resetToken)).as("reset link").isEqualTo(400);

        assertThat(verifyEmail(confirmation)).isEqualTo(204);
        assertThat(reset(resetToken, NEW)).as("still valid after confirming").isEqualTo(204);
    }

    @Test
    void resetEmailsOfAllUsersAreLimitedPerDay() {
        jdbc.update("INSERT INTO email_outbox (user_id, type, status, sent_at) "
                + "SELECT ?, 'PASSWORD_RESET', 'SENT', now() FROM generate_series(1, 40)", userId());

        assertThat(forgot(email)).isEqualTo(429);
        assertThat(forgot("unknown-" + UUID.randomUUID() + "@example.com")).isEqualTo(429);

        jdbc.update("UPDATE email_outbox SET created_at = now() - INTERVAL '25 hours' WHERE user_id = ?", userId());
        assertThat(forgot(email)).isEqualTo(204);
    }

    @Test
    void requestFromBeforeAMailOutageIsNotSent() {
        assertThat(forgot(email)).isEqualTo(204);
        jdbc.update("UPDATE email_outbox SET params = jsonb_build_object('requestedAt', ?::text) "
                + "WHERE user_id = ? AND type = 'PASSWORD_RESET'",
                Instant.now().minusSeconds(3700).toString(), userId());

        worker.sendDueEmails();

        assertThat(resetEmailStatuses()).containsExactly("SKIPPED");
    }

    @Test
    void expiredAndUnknownTokensAreRejected() {
        Instant now = Instant.now();
        tokens.save(userId(), EmailType.PASSWORD_RESET, TokenUtils.hash("expired-" + email), now.minusSeconds(1), now.minusSeconds(60));

        assertThat(reset("expired-" + email, NEW)).isEqualTo(400);
        assertThat(reset("unknown", NEW)).isEqualTo(400);
        assertThat(reset(" ", NEW)).isEqualTo(400);
        assertThat(login(OLD)).isEqualTo(200);
    }

    @Test
    void parallelResetsNeitherDeadlockNorBothSucceed() throws Exception {
        for (int i = 0; i < 5; i++) {
            String first = saveToken("first-" + i);
            String second = saveToken("second-" + i);

            assertThat(inParallel(() -> reset(first, NEW), () -> reset(second, NEW)))
                    .containsExactlyInAnyOrder(204, 400);
        }
    }

    @Test
    void refreshAndLoginDuringAResetCannotKeepAnOldSession() throws Exception {
        String token = saveToken("token");
        try (var executor = Executors.newFixedThreadPool(2)) {
            List<Future<Integer>> old = transaction.execute(status -> {
                service.reset(new ResetPasswordRequest(token, NEW));
                List<Future<Integer>> started = List.of(
                        executor.submit(this::refresh), executor.submit(() -> login(OLD)));
                awaitBlockedOnTheUser(2);
                return started;
            });

            assertThat(old.get(0).get()).as("refresh").isEqualTo(401);
            assertThat(old.get(1).get()).as("login with the old password").isEqualTo(401);
        }
        assertThat(jdbc.queryForObject("SELECT count(*) FROM refresh_token WHERE user_id = ?",
                Integer.class, userId())).isZero();
    }

    @Test
    void configOffersTheReset() {
        assertThat(client().get().uri("/api/auth/config").retrieve().body(AuthConfigResponse.class))
                .isEqualTo(new AuthConfigResponse(true, true));
    }

    /** Waits until this many statements wait for the lock on the user; below the lock timeout of 1 s in tests. */
    private void awaitBlockedOnTheUser(int count) {
        long deadline = System.nanoTime() + 900_000_000;
        int blocked = 0;
        while (blocked < count && System.nanoTime() < deadline) {
            jdbc.execute("SELECT pg_stat_clear_snapshot()"); // else the view stays the same within a transaction
            blocked = jdbc.queryForObject("SELECT count(*) FROM pg_stat_activity WHERE wait_event_type = 'Lock' "
                    + "AND query LIKE '%app_user%FOR SHARE'", Integer.class);
        }
        assertThat(blocked).as("waiting for the reset").isEqualTo(count);
    }

    private String saveToken(String name) {
        String token = name + email;
        Instant now = Instant.now();
        tokens.save(userId(), EmailType.PASSWORD_RESET, TokenUtils.hash(token), now.plusSeconds(60), now);
        return token;
    }

    /** Requests a link, sends the queued emails and returns the token in the newest one. */
    private String receiveLink() {
        assertThat(forgot(email)).isEqualTo(204);
        worker.sendDueEmails();
        Matcher matcher = LINK.matcher(MailpitTestcontainer.newestText(email));
        assertThat(matcher.find()).isTrue();
        return matcher.group(1);
    }

    private List<String> resetEmailStatuses() {
        return jdbc.queryForList("SELECT status FROM email_outbox WHERE user_id = ? AND type = 'PASSWORD_RESET'",
                String.class, userId());
    }

    private int forgot(String address) {
        return status("/api/auth/forgot-password", new ForgotPasswordRequest(address));
    }

    private int reset(String token, String password) {
        return status("/api/auth/reset-password", new ResetPasswordRequest(token, password));
    }

    private int verifyEmail(String token) {
        return status("/api/auth/verify-email", new VerifyEmailRequest(token));
    }

    private int login(String password) {
        return status("/api/auth/login", new LoginRequest(email, password));
    }

    private int refresh() {
        return status("/api/auth/refresh", new RefreshRequest(refreshToken));
    }

    private int status(String path, Object body) {
        ResponseEntity<Void> response = client().post().uri(path)
                .contentType(MediaType.APPLICATION_JSON)
                .body(body)
                .retrieve()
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

    private UUID userId() {
        return jdbc.queryForObject("SELECT id FROM app_user WHERE email = ?", UUID.class, email);
    }
}
