package com.github.aliandr13.zenmo.integration;

import com.github.aliandr13.zenmo.account.AccountType;
import com.github.aliandr13.zenmo.account.dto.AccountRequest;
import com.github.aliandr13.zenmo.account.dto.AccountResponse;
import com.github.aliandr13.zenmo.auth.dto.LoginRequest;
import com.github.aliandr13.zenmo.auth.dto.RegisterRequest;
import com.github.aliandr13.zenmo.auth.dto.TokensResponse;
import com.github.aliandr13.zenmo.common.RequestZoneClock;
import com.github.aliandr13.zenmo.statement.StatementStatus;
import com.github.aliandr13.zenmo.statement.dto.StatementRequest;
import com.github.aliandr13.zenmo.statement.dto.StatementResponse;
import com.github.aliandr13.zenmo.statement.dto.StatementSuggestion;
import com.github.aliandr13.zenmo.support.PostgresTestcontainer;
import com.github.aliandr13.zenmo.transaction.TransactionStatus;
import com.github.aliandr13.zenmo.transaction.dto.TransactionRequest;
import com.github.aliandr13.zenmo.transfer.dto.TransferRequest;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.boot.testcontainers.context.ImportTestcontainers;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.RestClient;
import static com.github.aliandr13.zenmo.account.AccountType.CHECKING;
import static com.github.aliandr13.zenmo.account.AccountType.CREDIT;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Statements of credit cards (ZEN-063). The app uses the real clock, so all dates are relative to today.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ImportTestcontainers(PostgresTestcontainer.class)
class StatementControllerIT {

    private static final LocalDate TODAY = LocalDate.now();
    /** The latest closed period: 10 days ago, due in 10 days. */
    private static final LocalDate CLOSING = TODAY.minusDays(10);
    private static final LocalDate DUE = TODAY.plusDays(10);

    @LocalServerPort
    private int port;

    private final RestClient client = IntegrationTestRestClient.create();
    private String token;

    @BeforeEach
    void setUp() {
        token = loginAndGetToken();
    }

    @Test
    void remainingCountsOnlyPostedCreditsAfterClosing() {
        AccountResponse checking = createAccount("Checking", CHECKING, "2000.00", null, null);
        AccountResponse card = createCard("Visa", "-450.00");
        StatementResponse created = createStatement(card.id(), CLOSING, DUE, "450.00");
        assertThat(created.remaining()).isEqualByComparingTo("450.00");
        assertThat(created.status()).isEqualTo(StatementStatus.DUE);

        transfer(checking.id(), card.id(), "100.00", TODAY.minusDays(5), TransactionStatus.POSTED); // counts
        transaction(card.id(), "50.00", TODAY.minusDays(3), TransactionStatus.POSTED); // refund: counts
        transfer(checking.id(), card.id(), "300.00", TODAY, TransactionStatus.PENDING); // not posted yet
        transaction(card.id(), "-20.00", TODAY.minusDays(2), TransactionStatus.POSTED); // purchase
        transaction(card.id(), "7.00", CLOSING, TransactionStatus.POSTED); // posted in the closed period

        StatementResponse s = listStatements(card.id()).getFirst();
        assertThat(s.paid()).isEqualByComparingTo("150.00");
        assertThat(s.remaining()).isEqualByComparingTo("300.00");
        assertThat(s.status()).isEqualTo(StatementStatus.PARTIAL);

        AccountResponse fetched = getAccount(card.id());
        assertThat(fetched.statementBalance()).isEqualByComparingTo("450.00");
        assertThat(fetched.lastStatement().remaining()).isEqualByComparingTo("300.00");
        assertThat(fetched.statementMissing()).isFalse();
        AccountResponse listed = listAccounts().stream().filter(a -> a.id().equals(card.id())).findFirst()
                .orElseThrow();
        assertThat(listed.lastStatement().remaining()).isEqualByComparingTo("300.00");

        transfer(checking.id(), card.id(), "300.00", TODAY, TransactionStatus.POSTED);
        assertThat(getAccount(card.id()).lastStatement().status()).isEqualTo(StatementStatus.PAID);
    }

    @Test
    void creditsAfterTheNextClosingCountForTheNewerStatement() {
        AccountResponse card = createCard("Visa", "0");
        LocalDate older = TODAY.minusDays(40);
        createStatement(card.id(), older, older.plusDays(20), "200.00");
        createStatement(card.id(), CLOSING, DUE, "80.00");
        transaction(card.id(), "200.00", TODAY.minusDays(25), TransactionStatus.POSTED);
        transaction(card.id(), "30.00", TODAY.minusDays(5), TransactionStatus.POSTED);

        List<StatementResponse> history = listStatements(card.id());

        assertThat(history).extracting(StatementResponse::closingDate).containsExactly(CLOSING, older);
        assertThat(history.get(0).paid()).isEqualByComparingTo("30.00");
        assertThat(history.get(0).remaining()).isEqualByComparingTo("50.00");
        assertThat(history.get(1).paid()).isEqualByComparingTo("200.00");
        assertThat(history.get(1).status()).isEqualTo(StatementStatus.PAID);
        assertThat(getAccount(card.id()).lastStatement().closingDate()).isEqualTo(CLOSING);
    }

    @Test
    void unpaidStatementPastItsDueDateIsOverdue() {
        AccountResponse card = createCard("Visa", "0");
        LocalDate closing = TODAY.minusDays(40);

        StatementResponse s = createStatement(card.id(), closing, TODAY.minusDays(15), "120.00");

        assertThat(s.status()).isEqualTo(StatementStatus.OVERDUE);
        // The period that closed 10 days ago (the card's closing day) has no statement yet.
        assertThat(getAccount(card.id()).statementMissing()).isTrue();
    }

    @Test
    void updateAndDeleteStatement() {
        AccountResponse card = createCard("Visa", "0");
        StatementResponse s = createStatement(card.id(), CLOSING, DUE, "100.00");

        StatementResponse updated = client.put()
                .uri(statementsUri(card.id()) + "/" + s.id())
                .contentType(MediaType.APPLICATION_JSON)
                .header(HttpHeaders.AUTHORIZATION, bearer())
                .body(new StatementRequest(CLOSING.minusDays(1), DUE.plusDays(1), new BigDecimal("101.50")))
                .retrieve()
                .body(StatementResponse.class);
        assertThat(updated.id()).isEqualTo(s.id());
        assertThat(updated.closingDate()).isEqualTo(CLOSING.minusDays(1));
        assertThat(updated.dueDate()).isEqualTo(DUE.plusDays(1));
        assertThat(updated.balance()).isEqualByComparingTo("101.50");

        assertThat(delete(card.id(), s.id())).isEqualTo(HttpStatus.NO_CONTENT);
        assertThat(delete(card.id(), s.id())).isEqualTo(HttpStatus.NO_CONTENT);
        assertThat(listStatements(card.id())).isEmpty();
        AccountResponse fetched = getAccount(card.id());
        assertThat(fetched.lastStatement()).isNull();
        assertThat(fetched.statementBalance()).isEqualByComparingTo(BigDecimal.ZERO);
        assertThat(fetched.statementMissing()).isTrue();
    }

    @Test
    void updateOfMissingStatementReturns404() {
        AccountResponse card = createCard("Visa", "0");

        assertStatus(HttpStatus.NOT_FOUND, () -> client.put()
                .uri(statementsUri(card.id()) + "/" + UUID.randomUUID())
                .contentType(MediaType.APPLICATION_JSON)
                .header(HttpHeaders.AUTHORIZATION, bearer())
                .body(new StatementRequest(CLOSING, DUE, BigDecimal.ONE))
                .retrieve()
                .toBodilessEntity());
    }

    @Test
    void invalidStatementsAreRejected() {
        AccountResponse card = createCard("Visa", "0");
        AccountResponse checking = createAccount("Checking", CHECKING, "0", null, null);
        createStatement(card.id(), CLOSING, DUE, "1.00");

        assertStatus(HttpStatus.CONFLICT, () -> createStatement(card.id(), CLOSING, DUE, "2.00"));
        assertStatus(HttpStatus.BAD_REQUEST, () -> createStatement(card.id(), CLOSING, CLOSING.minusDays(1), "1"));
        assertStatus(HttpStatus.BAD_REQUEST, () -> createStatement(card.id(), TODAY.plusDays(1), DUE, "1.00"));
        assertStatus(HttpStatus.BAD_REQUEST, () -> createStatement(card.id(), CLOSING, DUE, "1.001"));
        assertStatus(HttpStatus.BAD_REQUEST, () -> createStatement(checking.id(), CLOSING, DUE, "1.00"));
    }

    @Test
    void closingDateIsCheckedAgainstTodayInTheCallersZone() {
        AccountResponse card = createCard("Visa", "0");
        // UTC+14 is always a calendar day ahead of UTC-11.
        LocalDate kiritimatiToday = LocalDate.now(ZoneId.of("Pacific/Kiritimati"));

        assertStatus(HttpStatus.BAD_REQUEST,
                () -> createStatement(card.id(), kiritimatiToday, kiritimatiToday, "1.00", "Pacific/Pago_Pago"));
        StatementResponse created =
                createStatement(card.id(), kiritimatiToday, kiritimatiToday, "1.00", "Pacific/Kiritimati");

        assertThat(created.closingDate()).isEqualTo(kiritimatiToday);
    }

    @Test
    void anotherUsersCardIsNotFound() {
        AccountResponse card = createCard("Visa", "0");
        StatementResponse s = createStatement(card.id(), CLOSING, DUE, "1.00");
        token = loginAndGetToken();

        assertStatus(HttpStatus.NOT_FOUND, () -> listStatements(card.id()));
        assertStatus(HttpStatus.NOT_FOUND, () -> createStatement(card.id(), CLOSING.minusDays(30), CLOSING, "1"));
        assertStatus(HttpStatus.NOT_FOUND, () -> suggestion(card.id(), null));
        assertThat(delete(card.id(), s.id())).isEqualTo(HttpStatus.NO_CONTENT);
    }

    @Test
    void suggestionIsTheBalanceAtClosing() {
        AccountResponse card = createCard("Visa", "-250.00");
        // Posted on the closing day: still part of that statement.
        transaction(card.id(), "-20.00", CLOSING, TransactionStatus.POSTED);
        transaction(card.id(), "-50.00", TODAY.minusDays(5), TransactionStatus.POSTED);
        transaction(card.id(), "-9.00", TODAY, TransactionStatus.PENDING);

        StatementSuggestion s = suggestion(card.id(), CLOSING);
        assertThat(s.closingDate()).isEqualTo(CLOSING);
        // Current balance -320 (-250 - 20 - 50; PENDING doesn't count) without the -50 posted after closing.
        assertThat(s.balance()).isEqualByComparingTo("270.00");

        StatementSuggestion byDefault = suggestion(card.id(), null);
        assertThat(byDefault.closingDate()).isEqualTo(CLOSING);
        assertThat(byDefault.dueDate()).isEqualTo(DUE);

        assertStatus(HttpStatus.BAD_REQUEST, () -> suggestion(card.id(), TODAY.plusDays(1)));
    }

    @Test
    void accountPatchIgnoresLegacyStatementBalance() {
        AccountResponse card = createCard("Visa", "0");

        // Clients from before ZEN-063 still send statementBalance; it is ignored, not rejected.
        AccountResponse patched = client.patch()
                .uri(base() + "/api/accounts/" + card.id())
                .contentType(MediaType.APPLICATION_JSON)
                .header(HttpHeaders.AUTHORIZATION, bearer())
                .body("{\"name\": \"Visa 2\", \"statementBalance\": 123.45}")
                .retrieve()
                .body(AccountResponse.class);

        assertThat(patched.name()).isEqualTo("Visa 2");
        assertThat(patched.statementBalance()).isEqualByComparingTo(BigDecimal.ZERO);
        assertThat(listStatements(card.id())).isEmpty();
    }

    // --- helpers ---

    /** A card whose closing and payment due days put the latest closed period at {@link #CLOSING}, due at DUE. */
    private AccountResponse createCard(String name, String balance) {
        return createAccount(name, CREDIT, balance, DUE.getDayOfMonth(), CLOSING.getDayOfMonth());
    }

    private AccountResponse createAccount(String name, AccountType type, String balance, Integer dueDay,
                                          Integer closingDay) {
        return client.post()
                .uri(base() + "/api/accounts")
                .contentType(MediaType.APPLICATION_JSON)
                .header(HttpHeaders.AUTHORIZATION, bearer())
                .body(new AccountRequest(name, type, "USD", type == CREDIT ? new BigDecimal("5000.00") : null,
                        new BigDecimal(balance), dueDay, closingDay))
                .retrieve()
                .body(AccountResponse.class);
    }

    private AccountResponse getAccount(UUID id) {
        return client.get()
                .uri(base() + "/api/accounts/" + id)
                .header(HttpHeaders.AUTHORIZATION, bearer())
                .retrieve()
                .body(AccountResponse.class);
    }

    private List<AccountResponse> listAccounts() {
        return client.get()
                .uri(base() + "/api/accounts")
                .header(HttpHeaders.AUTHORIZATION, bearer())
                .retrieve()
                .body(new ParameterizedTypeReference<>() {
                });
    }

    private StatementResponse createStatement(UUID accountId, LocalDate closing, LocalDate due, String balance) {
        return createStatement(accountId, closing, due, balance, ZoneId.systemDefault().getId());
    }

    private StatementResponse createStatement(UUID accountId, LocalDate closing, LocalDate due, String balance,
                                              String zone) {
        return client.post()
                .uri(statementsUri(accountId))
                .contentType(MediaType.APPLICATION_JSON)
                .header(HttpHeaders.AUTHORIZATION, bearer())
                .header(RequestZoneClock.HEADER, zone)
                .body(new StatementRequest(closing, due, new BigDecimal(balance)))
                .retrieve()
                .body(StatementResponse.class);
    }

    private List<StatementResponse> listStatements(UUID accountId) {
        return client.get()
                .uri(statementsUri(accountId))
                .header(HttpHeaders.AUTHORIZATION, bearer())
                .retrieve()
                .body(new ParameterizedTypeReference<>() {
                });
    }

    private StatementSuggestion suggestion(UUID accountId, LocalDate closingDate) {
        String query = closingDate != null ? "?closingDate=" + closingDate : "";
        return client.get()
                .uri(statementsUri(accountId) + "/suggestion" + query)
                .header(HttpHeaders.AUTHORIZATION, bearer())
                .retrieve()
                .body(StatementSuggestion.class);
    }

    private HttpStatus delete(UUID accountId, UUID id) {
        return HttpStatus.valueOf(client.delete()
                .uri(statementsUri(accountId) + "/" + id)
                .header(HttpHeaders.AUTHORIZATION, bearer())
                .retrieve()
                .toBodilessEntity()
                .getStatusCode()
                .value());
    }

    private void transaction(UUID accountId, String amount, LocalDate postDate, TransactionStatus status) {
        client.post()
                .uri(base() + "/api/transactions")
                .contentType(MediaType.APPLICATION_JSON)
                .header(HttpHeaders.AUTHORIZATION, bearer())
                .body(new TransactionRequest(accountId, null, postDate,
                        status == TransactionStatus.POSTED ? postDate : null, new BigDecimal(amount), "USD", null,
                        null, status, null))
                .retrieve()
                .toBodilessEntity();
    }

    private void transfer(UUID from, UUID to, String amount, LocalDate postDate, TransactionStatus status) {
        client.post()
                .uri(base() + "/api/transfers")
                .contentType(MediaType.APPLICATION_JSON)
                .header(HttpHeaders.AUTHORIZATION, bearer())
                .body(new TransferRequest(from, to, new BigDecimal(amount), postDate,
                        status == TransactionStatus.POSTED ? postDate : null, null, status))
                .retrieve()
                .toBodilessEntity();
    }

    private static void assertStatus(HttpStatus status, Runnable call) {
        assertThatThrownBy(call::run)
                .isInstanceOf(HttpClientErrorException.class)
                .satisfies(e -> assertThat(((HttpClientErrorException) e).getStatusCode()).isEqualTo(status));
    }

    private String statementsUri(UUID accountId) {
        return base() + "/api/accounts/" + accountId + "/statements";
    }

    private String loginAndGetToken() {
        String email = "statement-" + UUID.randomUUID() + "@example.com";
        client.post()
                .uri(base() + "/api/auth/register")
                .contentType(MediaType.APPLICATION_JSON)
                .body(new RegisterRequest(email, "password123"))
                .retrieve()
                .toBodilessEntity();
        return client.post()
                .uri(base() + "/api/auth/login")
                .contentType(MediaType.APPLICATION_JSON)
                .body(new LoginRequest(email, "password123"))
                .retrieve()
                .body(TokensResponse.class)
                .accessToken();
    }

    private String bearer() {
        return "Bearer " + token;
    }

    private String base() {
        return "http://localhost:" + port;
    }
}
