package com.github.aliandr13.zenmo.integration;

import com.github.aliandr13.zenmo.account.AccountType;
import com.github.aliandr13.zenmo.account.dto.AccountRequest;
import com.github.aliandr13.zenmo.account.dto.AccountResponse;
import com.github.aliandr13.zenmo.auth.dto.LoginRequest;
import com.github.aliandr13.zenmo.auth.dto.RegisterRequest;
import com.github.aliandr13.zenmo.auth.dto.TokensResponse;
import com.github.aliandr13.zenmo.bill.BillCycle;
import com.github.aliandr13.zenmo.bill.dto.BillRequest;
import com.github.aliandr13.zenmo.bill.dto.BillResponse;
import com.github.aliandr13.zenmo.common.RequestZoneClock;
import com.github.aliandr13.zenmo.support.PostgresTestcontainer;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.boot.testcontainers.context.ImportTestcontainers;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.RestClient;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Recurring monthly bills (#24). The app uses the real clock; requests send the JVM's zone so "today" here matches
 * the server's.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ImportTestcontainers(PostgresTestcontainer.class)
class BillControllerIT {

    private static final String ZONE = ZoneId.systemDefault().getId();

    @LocalServerPort
    private int port;

    /** Archives accounts directly: the API has no way to archive one yet. */
    @Autowired
    private JdbcTemplate jdbcTemplate;

    private final RestClient client = IntegrationTestRestClient.create();
    private String token;

    @BeforeEach
    void setUp() {
        token = loginAndGetToken();
    }

    @Test
    void createListUpdateDelete() {
        AccountResponse checking = createAccount("Checking", AccountType.CHECKING, "USD");

        LocalDate before = LocalDate.now();
        BillResponse phone = create(new BillRequest("  Phone ", 31, new BigDecimal("45.50"), "usd", checking.id()));
        assertThat(phone.id()).isNotNull();
        assertThat(phone.name()).isEqualTo("Phone");
        assertThat(phone.dueDay()).isEqualTo(31);
        assertThat(phone.expectedAmount()).isEqualByComparingTo("45.50");
        assertThat(phone.currency()).isEqualTo("USD");
        assertThat(phone.accountId()).isEqualTo(checking.id());
        assertThat(phone.nextDueDate()).isIn(nextDueDates(31, before));
        assertThat(phone.createdAt()).isNotNull();
        BillResponse rent = create(new BillRequest("rent", 1, new BigDecimal("1500"), "USD", null));

        assertThat(list()).extracting(BillResponse::name).containsExactly("Phone", "rent");

        before = LocalDate.now();
        BillResponse updated = update(phone.id(),
                new BillRequest("Mobile", 10, new BigDecimal("50.00"), "USD", null));
        assertThat(updated.id()).isEqualTo(phone.id());
        assertThat(updated.name()).isEqualTo("Mobile");
        assertThat(updated.dueDay()).isEqualTo(10);
        assertThat(updated.accountId()).isNull();
        assertThat(updated.createdAt()).isEqualTo(phone.createdAt());
        assertThat(updated.nextDueDate()).isIn(nextDueDates(10, before));
        before = LocalDate.now();
        BillResponse listed = list().stream().filter(b -> b.id().equals(phone.id())).findFirst().orElseThrow();
        assertSameBill(listed, updated, before);

        assertThat(delete(rent.id())).isEqualTo(HttpStatus.NO_CONTENT);
        assertThat(delete(rent.id())).isEqualTo(HttpStatus.NO_CONTENT); // idempotent
        assertThat(list()).extracting(BillResponse::id).containsExactly(phone.id());
    }

    @Test
    void billDueTodayIsUpcoming() {
        LocalDate today = LocalDate.now();
        BillResponse bill = create(new BillRequest("Today", today.getDayOfMonth(), BigDecimal.TEN, "USD", null));

        // Past midnight during the request, the server's today is a day later and the bill is due next month.
        assertThat(bill.nextDueDate()).isIn(today, BillCycle.nextDueDate(today.getDayOfMonth(), LocalDate.now()));
    }

    @Test
    void invalidRequestsAreRejected() {
        assertStatus(HttpStatus.BAD_REQUEST, () -> create(new BillRequest(" ", 5, BigDecimal.TEN, "USD", null)));
        assertStatus(HttpStatus.BAD_REQUEST, () -> create(new BillRequest("A", 0, BigDecimal.TEN, "USD", null)));
        assertStatus(HttpStatus.BAD_REQUEST, () -> create(new BillRequest("A", 32, BigDecimal.TEN, "USD", null)));
        assertStatus(HttpStatus.BAD_REQUEST, () -> create(new BillRequest("A", null, BigDecimal.TEN, "USD", null)));
        assertStatus(HttpStatus.BAD_REQUEST, () -> create(new BillRequest("A", 5, BigDecimal.ZERO, "USD", null)));
        assertStatus(HttpStatus.BAD_REQUEST,
                () -> create(new BillRequest("A", 5, new BigDecimal("1.005"), "USD", null)));
        assertStatus(HttpStatus.BAD_REQUEST, () -> create(new BillRequest("A", 5, BigDecimal.TEN, "US", null)));
        assertStatus(HttpStatus.BAD_REQUEST, () -> create(new BillRequest("A", 5, BigDecimal.TEN, null, null)));
        assertThat(list()).isEmpty();
    }

    @Test
    void duplicateNameIgnoringCaseIsConflict() {
        create(new BillRequest("Phone", 5, BigDecimal.TEN, "USD", null));
        BillResponse rent = create(new BillRequest("Rent", 1, BigDecimal.TEN, "USD", null));

        assertStatus(HttpStatus.CONFLICT, () -> create(new BillRequest(" PHONE ", 7, BigDecimal.ONE, "USD", null)));
        assertStatus(HttpStatus.CONFLICT,
                () -> update(rent.id(), new BillRequest("phone", 1, BigDecimal.TEN, "USD", null)));
        // Keeping its own name (in another case) is fine.
        assertThat(update(rent.id(), new BillRequest("RENT", 1, BigDecimal.TEN, "USD", null)).name())
                .isEqualTo("RENT");
    }

    @Test
    void payingAccountMustBeOwnNonLoanInSameCurrency() {
        AccountResponse eur = createAccount("Euro", AccountType.CHECKING, "EUR");
        AccountResponse loan = createLoan("Car");

        assertStatus(HttpStatus.BAD_REQUEST,
                () -> create(new BillRequest("Phone", 5, BigDecimal.TEN, "USD", eur.id())));
        assertStatus(HttpStatus.BAD_REQUEST,
                () -> create(new BillRequest("Phone", 5, BigDecimal.TEN, "USD", loan.id())));
        assertStatus(HttpStatus.BAD_REQUEST,
                () -> create(new BillRequest("Phone", 5, BigDecimal.TEN, "USD", UUID.randomUUID())));

        String mine = token;
        token = loginAndGetToken();
        assertStatus(HttpStatus.BAD_REQUEST,
                () -> create(new BillRequest("Phone", 5, BigDecimal.TEN, "EUR", eur.id())));
        token = mine;
        assertThat(create(new BillRequest("Phone", 5, BigDecimal.TEN, "eur", eur.id())).accountId())
                .isEqualTo(eur.id());
    }

    @Test
    void archivedAccountPaysOnlyTheBillsItAlreadyPays() {
        AccountResponse old = createAccount("Old checking", AccountType.CHECKING, "USD");
        AccountResponse current = createAccount("Checking", AccountType.CHECKING, "USD");
        BillResponse phone = create(new BillRequest("Phone", 5, BigDecimal.TEN, "USD", old.id()));
        BillResponse rent = create(new BillRequest("Rent", 1, BigDecimal.TEN, "USD", current.id()));
        assertThat(jdbcTemplate.update("UPDATE account SET archived = TRUE WHERE id = ?", old.id())).isEqualTo(1);

        assertStatus(HttpStatus.BAD_REQUEST,
                () -> create(new BillRequest("Water", 5, BigDecimal.TEN, "USD", old.id())));
        BillResponse kept = update(phone.id(), new BillRequest("Phone", 6, BigDecimal.ONE, "USD", old.id()));
        assertThat(kept.accountId()).isEqualTo(old.id());
        assertThat(kept.dueDay()).isEqualTo(6);
        assertStatus(HttpStatus.BAD_REQUEST,
                () -> update(rent.id(), new BillRequest("Rent", 1, BigDecimal.TEN, "USD", old.id())));
        assertThat(list()).filteredOn(b -> b.id().equals(rent.id())).singleElement()
                .extracting(BillResponse::accountId).isEqualTo(current.id());
    }

    @Test
    void accountCurrencyCannotChangeWhileBillsUseIt() {
        AccountResponse checking = createAccount("Checking", AccountType.CHECKING, "USD");
        BillResponse phone = create(new BillRequest("Phone", 5, BigDecimal.TEN, "USD", checking.id()));

        assertStatus(HttpStatus.CONFLICT, () -> patchCurrency(checking.id(), "EUR"));
        patchCurrency(checking.id(), "usd"); // same currency, other case: allowed

        update(phone.id(), new BillRequest("Phone", 5, BigDecimal.TEN, "USD", null));
        assertThat(patchCurrency(checking.id(), "EUR").currency()).isEqualTo("EUR");
    }

    @Test
    void billsOfAnotherUserAreInvisible() {
        BillResponse phone = create(new BillRequest("Phone", 5, BigDecimal.TEN, "USD", null));

        String mine = token;
        token = loginAndGetToken();
        assertThat(list()).isEmpty();
        assertStatus(HttpStatus.NOT_FOUND,
                () -> update(phone.id(), new BillRequest("Mine", 5, BigDecimal.ONE, "USD", null)));
        assertThat(delete(phone.id())).isEqualTo(HttpStatus.NO_CONTENT);
        // The other user can use the same name.
        create(new BillRequest("Phone", 5, BigDecimal.TEN, "USD", null));

        token = mine;
        LocalDate before = LocalDate.now();
        List<BillResponse> bills = list();
        assertThat(bills).hasSize(1);
        assertSameBill(bills.getFirst(), phone, before); // amount stored and returned as 10.00
    }

    @Test
    void updateOfMissingBillIsNotFound() {
        assertStatus(HttpStatus.NOT_FOUND,
                () -> update(UUID.randomUUID(), new BillRequest("Phone", 5, BigDecimal.TEN, "USD", null)));
    }

    @Test
    void deletingThePayingAccountKeepsTheBillWithoutAccount() {
        AccountResponse checking = createAccount("Checking", AccountType.CHECKING, "USD");
        BillResponse phone = create(new BillRequest("Phone", 5, BigDecimal.TEN, "USD", checking.id()));

        client.delete()
                .uri(base() + "/api/accounts/" + checking.id())
                .header(HttpHeaders.AUTHORIZATION, bearer())
                .retrieve()
                .toBodilessEntity();

        BillResponse after = list().getFirst();
        assertThat(after.id()).isEqualTo(phone.id());
        assertThat(after.accountId()).isNull();
    }

    /**
     * Asserts that {@code actual} equals {@code expected} except for {@code nextDueDate}, which each request computes
     * on its own (they may fall on both sides of midnight); that one is checked against the request sent on
     * {@code before}.
     */
    private static void assertSameBill(BillResponse actual, BillResponse expected, LocalDate before) {
        assertThat(actual).usingRecursiveComparison().ignoringFields("nextDueDate").isEqualTo(expected);
        assertThat(actual.nextDueDate()).isIn(nextDueDates(actual.dueDay(), before));
    }

    /**
     * The next due dates the server may have computed for a request sent on {@code before}: as of that day, or as of
     * today when the request crossed midnight.
     */
    private static List<LocalDate> nextDueDates(int dueDay, LocalDate before) {
        return List.of(BillCycle.nextDueDate(dueDay, before), BillCycle.nextDueDate(dueDay, LocalDate.now()));
    }

    private BillResponse create(BillRequest request) {
        return client.post()
                .uri(base() + "/api/bills")
                .contentType(MediaType.APPLICATION_JSON)
                .header(HttpHeaders.AUTHORIZATION, bearer())
                .header(RequestZoneClock.HEADER, ZONE)
                .body(request)
                .retrieve()
                .body(BillResponse.class);
    }

    private BillResponse update(UUID id, BillRequest request) {
        return client.put()
                .uri(base() + "/api/bills/" + id)
                .contentType(MediaType.APPLICATION_JSON)
                .header(HttpHeaders.AUTHORIZATION, bearer())
                .header(RequestZoneClock.HEADER, ZONE)
                .body(request)
                .retrieve()
                .body(BillResponse.class);
    }

    private List<BillResponse> list() {
        return client.get()
                .uri(base() + "/api/bills")
                .header(HttpHeaders.AUTHORIZATION, bearer())
                .header(RequestZoneClock.HEADER, ZONE)
                .retrieve()
                .body(new ParameterizedTypeReference<>() {
                });
    }

    private HttpStatus delete(UUID id) {
        return HttpStatus.valueOf(client.delete()
                .uri(base() + "/api/bills/" + id)
                .header(HttpHeaders.AUTHORIZATION, bearer())
                .retrieve()
                .toBodilessEntity()
                .getStatusCode()
                .value());
    }

    private AccountResponse patchCurrency(UUID accountId, String currency) {
        return client.patch()
                .uri(base() + "/api/accounts/" + accountId)
                .contentType(MediaType.APPLICATION_JSON)
                .header(HttpHeaders.AUTHORIZATION, bearer())
                .body(Map.of("currency", currency))
                .retrieve()
                .body(AccountResponse.class);
    }

    private AccountResponse createAccount(String name, AccountType type, String currency) {
        return postAccount(new AccountRequest(name, type, currency, null, BigDecimal.ZERO, null, null));
    }

    private AccountResponse createLoan(String name) {
        return postAccount(new AccountRequest(name, AccountType.LOAN, "USD", null, null, null, null,
                new BigDecimal("1000.00"), LocalDate.now().minusMonths(1), null));
    }

    private AccountResponse postAccount(AccountRequest request) {
        return client.post()
                .uri(base() + "/api/accounts")
                .contentType(MediaType.APPLICATION_JSON)
                .header(HttpHeaders.AUTHORIZATION, bearer())
                .body(request)
                .retrieve()
                .body(AccountResponse.class);
    }

    private static void assertStatus(HttpStatus status, Runnable call) {
        assertThatThrownBy(call::run)
                .isInstanceOf(HttpClientErrorException.class)
                .satisfies(e -> assertThat(((HttpClientErrorException) e).getStatusCode()).isEqualTo(status));
    }

    private String loginAndGetToken() {
        String email = "bill-" + UUID.randomUUID() + "@example.com";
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
