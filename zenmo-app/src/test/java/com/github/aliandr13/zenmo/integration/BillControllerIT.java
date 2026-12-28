package com.github.aliandr13.zenmo.integration;

import com.github.aliandr13.zenmo.account.AccountType;
import com.github.aliandr13.zenmo.account.dto.AccountRequest;
import com.github.aliandr13.zenmo.account.dto.AccountResponse;
import com.github.aliandr13.zenmo.auth.dto.LoginRequest;
import com.github.aliandr13.zenmo.auth.dto.RegisterRequest;
import com.github.aliandr13.zenmo.auth.dto.TokensResponse;
import com.github.aliandr13.zenmo.bill.BillCycle;
import com.github.aliandr13.zenmo.bill.BillStatus;
import com.github.aliandr13.zenmo.bill.dto.BillRequest;
import com.github.aliandr13.zenmo.bill.dto.BillResponse;
import com.github.aliandr13.zenmo.common.RequestZoneClock;
import com.github.aliandr13.zenmo.support.PostgresTestcontainer;
import com.github.aliandr13.zenmo.transaction.TransactionStatus;
import com.github.aliandr13.zenmo.transaction.dto.TransactionRequest;
import com.github.aliandr13.zenmo.transaction.dto.TransactionResponse;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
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
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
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

    @Autowired
    private PlatformTransactionManager transactionManager;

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
        assertThat(patchCurrency(checking.id(), "usd").currency()).isEqualTo("USD"); // other case: no change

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

    @Test
    void linkedExpensesDecideThePaidState() {
        AccountResponse checking = createAccount("Checking", AccountType.CHECKING, "USD");
        // Due on the 28th, a day every month has.
        BillResponse phone = create(new BillRequest("Phone", 28, new BigDecimal("45.00"), "USD", checking.id()));
        assertThat(phone.status()).isEqualTo(BillStatus.DUE); // new: the missed due date is before it existed
        assertThat(phone.paidThisCycle()).isEqualByComparingTo("0");
        assertThat(phone.lastPaidDate()).isNull();
        // Tracked for a year, unpaid: overdue with the due date just passed.
        jdbcTemplate.update("UPDATE bills SET tracked_since = now() - INTERVAL '1 year' WHERE id = ?", phone.id());
        LocalDate today = LocalDate.now();
        BillResponse overdue = only(list());
        assertThat(overdue.status()).isEqualTo(BillStatus.OVERDUE);
        assertThat(overdue.nextDueDate()).isBefore(today.plusDays(1)); // today, if the request crossed midnight

        // A late payment (the day after the missed due date, nearer it than the next one) settles the missed cycle:
        // due again, on the next due date.
        LocalDate dayAfter = overdue.nextDueDate().plusDays(1);
        TransactionResponse late = createTxn(expense(checking.id(), "-40.00", dayAfter, phone.id()));
        assertThat(late.billId()).isEqualTo(phone.id());
        assertThat(getTxn(late.id()).billId()).isEqualTo(phone.id());
        BillResponse due = only(list());
        assertThat(due.status()).isEqualTo(BillStatus.DUE);
        assertThat(due.lastPaidDate()).isEqualTo(dayAfter);
        assertThat(due.nextDueDate()).isIn(nextDueDates(28, today));

        // The next payment pays the current cycle (pending counts too): the due date moves to next month.
        TransactionResponse paid = createTxn(expense(checking.id(), "-45.00", dayAfter, phone.id()));
        BillResponse settled = only(list());
        assertThat(settled.status()).isEqualTo(BillStatus.PAID);
        assertThat(settled.paidThisCycle()).isEqualByComparingTo("45.00");
        assertThat(settled.nextDueDate()).isAfter(due.nextDueDate());

        // Unlinking (full replace without billId) makes the cycle unpaid again.
        TransactionRequest unlinked = expense(checking.id(), "-45.00", dayAfter, null);
        assertThat(updateTxn(paid.id(), unlinked).billId()).isNull();
        assertThat(only(list()).status()).isEqualTo(BillStatus.DUE);

        // Deleting the bill keeps its payments as plain expenses.
        delete(phone.id());
        assertThat(getTxn(late.id()).billId()).isNull();
    }

    @Test
    void onlyAnExpenseInTheBillsCurrencyOfTheUserPaysIt() {
        AccountResponse checking = createAccount("Checking", AccountType.CHECKING, "USD");
        AccountResponse euro = createAccount("Euro", AccountType.CHECKING, "EUR");
        BillResponse phone = create(new BillRequest("Phone", 5, BigDecimal.TEN, "USD", null));
        LocalDate today = LocalDate.now();

        assertStatus(HttpStatus.BAD_REQUEST, () -> createTxn(expense(checking.id(), "10.00", today, phone.id())));
        assertStatus(HttpStatus.BAD_REQUEST, () -> createTxn(new TransactionRequest(euro.id(), null, today, today,
                new BigDecimal("-10.00"), "EUR", null, null, TransactionStatus.POSTED, phone.id())));
        assertStatus(HttpStatus.BAD_REQUEST,
                () -> createTxn(expense(checking.id(), "-10.00", today, UUID.randomUUID())));

        String mine = token;
        token = loginAndGetToken();
        AccountResponse other = createAccount("Other", AccountType.CHECKING, "USD");
        assertStatus(HttpStatus.BAD_REQUEST, () -> createTxn(expense(other.id(), "-10.00", today, phone.id())));
        token = mine;
        assertThat(only(list()).lastPaidDate()).isNull();
    }

    @Test
    void currencyCannotChangeWhilePaymentsInTheOldOneAreLinked() {
        AccountResponse checking = createAccount("Checking", AccountType.CHECKING, "USD");
        BillResponse phone = create(new BillRequest("Phone", 5, BigDecimal.TEN, "USD", null));
        TransactionResponse paid = createTxn(expense(checking.id(), "-10.00", LocalDate.now(), phone.id()));

        assertStatus(HttpStatus.CONFLICT,
                () -> update(phone.id(), new BillRequest("Phone", 5, BigDecimal.TEN, "EUR", null)));
        assertThat(only(list()).currency()).isEqualTo("USD");

        updateTxn(paid.id(), expense(checking.id(), "-10.00", LocalDate.now(), null));
        assertThat(update(phone.id(), new BillRequest("Phone", 5, BigDecimal.TEN, "EUR", null)).currency())
                .isEqualTo("EUR");
    }

    /**
     * #55: a bill update takes the locks in the order a transaction save does (the account, then the bill), so the two
     * can't deadlock. This test holds the account lock a transaction save takes, waits until the bill update blocks on
     * it, then share-locks the bill, as {@code validateBill} does: had the update locked the bill first, that would
     * deadlock.
     *
     * <p>Timing budget: once the update waits for the account, the test profile's {@code lock_timeout=1s} gives this
     * transaction 1 s to see it, lock the bill and commit, else the update gets a 409 although the order is right.
     * That normally takes a few tens of milliseconds.
     */
    @Test
    void billUpdateLocksThePayingAccountBeforeTheBill() throws Exception {
        AccountResponse checking = createAccount("Checking", AccountType.CHECKING, "USD");
        BillResponse phone = create(new BillRequest("Phone", 5, BigDecimal.TEN, "USD", checking.id()));
        ExecutorService pool = Executors.newSingleThreadExecutor();
        try {
            Future<BillResponse> updated = new TransactionTemplate(transactionManager).execute(tx -> {
                jdbcTemplate.queryForObject("SELECT id FROM account WHERE id = ? FOR NO KEY UPDATE", UUID.class,
                        checking.id());
                // Takes the activity snapshot before the update runs, so the wait below must see past it (CI did).
                jdbcTemplate.queryForObject("SELECT count(*) FROM pg_stat_activity", Long.class);
                Future<BillResponse> update = pool.submit(() -> update(phone.id(),
                        new BillRequest("Mobile", 5, BigDecimal.TEN, "USD", checking.id())));
                awaitBlockedByThisTransaction(update, "% FROM account %FOR SHARE"); // BillService's account lock
                jdbcTemplate.queryForObject("SELECT id FROM bills WHERE id = ? FOR SHARE", UUID.class, phone.id());
                return update;
            });
            assertThat(updated.get(10, TimeUnit.SECONDS).name()).isEqualTo("Mobile");
        } finally {
            pool.shutdownNow();
        }
    }

    /**
     * Waits until a session running a query {@code LIKE queryPattern} waits for a lock this transaction holds
     * ({@code request} must not end first). Matching the query keeps another session (e.g. of a parallel test) from
     * ending the wait too early.
     */
    private void awaitBlockedByThisTransaction(Future<?> request, String queryPattern) {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        while (!isBlockedByThisTransaction(queryPattern)) {
            assertThat(request).as("request ended before it blocked").isNotDone();
            assertThat(System.nanoTime()).as("request never blocked").isLessThan(deadline);
            try {
                Thread.sleep(10);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException(e);
            }
        }
    }

    /**
     * Within a transaction Postgres keeps the first {@code pg_stat_activity} snapshot until it ends, so the snapshot
     * is cleared first: else every poll would see the sessions and queries of the first one.
     */
    private boolean isBlockedByThisTransaction(String queryPattern) {
        jdbcTemplate.execute("SELECT pg_stat_clear_snapshot()");
        return Boolean.TRUE.equals(jdbcTemplate.queryForObject("SELECT EXISTS (SELECT 1 FROM pg_stat_activity"
                + " WHERE pg_backend_pid() = ANY (pg_blocking_pids(pid)) AND query LIKE ?)", Boolean.class,
                queryPattern));
    }

    @Test
    void trackingStartsWhenTheBillIsCreated() {
        BillResponse phone = create(new BillRequest("Phone", 5, BigDecimal.TEN, "USD", null));

        assertThat(jdbcTemplate.queryForObject("SELECT tracked_since = created_at FROM bills WHERE id = ?",
                Boolean.class, phone.id())).isTrue();
    }

    private static BillResponse only(List<BillResponse> bills) {
        assertThat(bills).hasSize(1);
        return bills.getFirst();
    }

    private static TransactionRequest expense(UUID accountId, String amount, LocalDate date, UUID billId) {
        return new TransactionRequest(accountId, null, date, null, new BigDecimal(amount), "USD", null, null,
                TransactionStatus.PENDING, billId);
    }

    private TransactionResponse createTxn(TransactionRequest request) {
        return client.post()
                .uri(base() + "/api/transactions")
                .contentType(MediaType.APPLICATION_JSON)
                .header(HttpHeaders.AUTHORIZATION, bearer())
                .body(request)
                .retrieve()
                .body(TransactionResponse.class);
    }

    private TransactionResponse updateTxn(UUID id, TransactionRequest request) {
        return client.put()
                .uri(base() + "/api/transactions/" + id)
                .contentType(MediaType.APPLICATION_JSON)
                .header(HttpHeaders.AUTHORIZATION, bearer())
                .body(request)
                .retrieve()
                .body(TransactionResponse.class);
    }

    private TransactionResponse getTxn(UUID id) {
        return client.get()
                .uri(base() + "/api/transactions/" + id)
                .header(HttpHeaders.AUTHORIZATION, bearer())
                .retrieve()
                .body(TransactionResponse.class);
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
