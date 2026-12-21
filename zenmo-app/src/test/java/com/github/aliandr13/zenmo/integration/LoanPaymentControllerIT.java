package com.github.aliandr13.zenmo.integration;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.github.aliandr13.zenmo.account.AccountType;
import com.github.aliandr13.zenmo.account.dto.AccountPatchRequest;
import com.github.aliandr13.zenmo.account.dto.AccountRequest;
import com.github.aliandr13.zenmo.account.dto.AccountResponse;
import com.github.aliandr13.zenmo.auth.dto.LoginRequest;
import com.github.aliandr13.zenmo.auth.dto.RegisterRequest;
import com.github.aliandr13.zenmo.auth.dto.TokensResponse;
import com.github.aliandr13.zenmo.category.dto.CategoryRequest;
import com.github.aliandr13.zenmo.category.dto.CategoryResponse;
import com.github.aliandr13.zenmo.loan.dto.LoanPaymentRequest;
import com.github.aliandr13.zenmo.loan.dto.LoanPaymentResponse;
import com.github.aliandr13.zenmo.support.PostgresTestcontainer;
import com.github.aliandr13.zenmo.transaction.TransactionStatus;
import com.github.aliandr13.zenmo.transaction.dto.TransactionRequest;
import com.github.aliandr13.zenmo.transaction.dto.TransactionResponse;
import com.github.aliandr13.zenmo.transfer.dto.TransferRequest;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.boot.testcontainers.context.ImportTestcontainers;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.RestClient;
import static com.github.aliandr13.zenmo.transaction.TransactionStatus.PENDING;
import static com.github.aliandr13.zenmo.transaction.TransactionStatus.POSTED;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ImportTestcontainers(PostgresTestcontainer.class)
class LoanPaymentControllerIT {

    private static final LocalDate START = LocalDate.of(2024, 3, 16);
    private static final LocalDate DAY = LocalDate.of(2024, 4, 1);

    @LocalServerPort
    private int port;

    private final RestClient client = IntegrationTestRestClient.create();
    private String token;

    @JsonIgnoreProperties(ignoreUnknown = true)
    private record PageResponse(List<TransactionResponse> content, long totalElements) {
    }

    @BeforeEach
    void setUp() {
        token = loginAndGetToken();
    }

    @Test
    void historyOfSpreadsheetRowsShowsRemainingAndPaidPercent() {
        AccountResponse loan = createLoan("32159.30");
        assertThat(loan.currentBalance()).isEqualByComparingTo("-32159.30");

        create(loan.id(), request(DAY, "545.86", "95.15", null, null));
        create(loan.id(), request(LocalDate.of(2024, 4, 8), "208.59", "0.00", null, null));
        create(loan.id(), request(LocalDate.of(2024, 4, 10), "1500.00", "0.00", null, null));

        List<LoanPaymentResponse> history = list(loan.id());
        assertThat(history).extracting(LoanPaymentResponse::paymentDate).containsExactly(
                LocalDate.of(2024, 4, 10), LocalDate.of(2024, 4, 8), DAY);
        assertThat(history).extracting(r -> r.remaining().toPlainString())
                .containsExactly("30000.00", "31500.00", "31708.59");
        assertThat(history).extracting(r -> r.paidPercent().toPlainString())
                .containsExactly("6.71", "2.05", "1.40");
        assertThat(history.getLast().principal()).isEqualByComparingTo("450.71");

        AccountResponse after = account(loan.id());
        assertThat(after.currentBalance()).isEqualByComparingTo("-30000.00");
        assertThat(after.loanPrincipalPaid()).isEqualByComparingTo("2159.30");
        assertThat(after.loanInterestPaid()).isEqualByComparingTo("95.15");
        assertThat(accounts()).filteredOn(a -> a.id().equals(loan.id())).singleElement()
                .satisfies(a -> assertThat(a.loanPrincipalPaid()).isEqualByComparingTo("2159.30"));

        // Payment, interest, payment, payment: all on the loan, all marked as loan payment parts.
        assertThat(transactions(loan.id())).hasSize(4)
                .allSatisfy(t -> assertThat(t.loanPaymentId()).isNotNull());
    }

    @Test
    void paymentFromCheckingMovesBothBalancesAndCanBeEditedAndDeleted() {
        AccountResponse loan = createLoan("10000.00");
        AccountResponse checking = createChecking("Checking", "2000.00");
        CategoryResponse interest = createCategory("Interest");

        LoanPaymentResponse created = create(loan.id(),
                request(DAY, "600.00", "100.00", checking.id(), interest.id()));
        assertThat(created.fromAccountId()).isEqualTo(checking.id());
        assertThat(created.transferId()).isNotNull();
        assertThat(created.interestCategoryId()).isEqualTo(interest.id());
        assertThat(created.remaining()).isEqualByComparingTo("9500.00");
        assertThat(balance(checking.id())).isEqualByComparingTo("1400.00");
        assertThat(balance(loan.id())).isEqualByComparingTo("-9500.00");
        assertThat(transactions(checking.id())).singleElement().satisfies(t -> {
            assertThat(t.amount()).isEqualByComparingTo("-600.00");
            assertThat(t.counterpartAccountId()).isEqualTo(loan.id());
            assertThat(t.loanPaymentId()).isEqualTo(created.id());
        });

        // Edit: no paying account any more (already reflected in checking), less interest.
        LoanPaymentResponse updated = update(loan.id(), created.id(),
                request(DAY, "600.00", "50.00", null, null));
        assertThat(updated.id()).isEqualTo(created.id());
        assertThat(updated.fromAccountId()).isNull();
        assertThat(updated.transferId()).isNull();
        assertThat(updated.principal()).isEqualByComparingTo("550.00");
        assertThat(balance(checking.id())).isEqualByComparingTo("2000.00");
        assertThat(balance(loan.id())).isEqualByComparingTo("-9450.00");
        assertThat(transactions(checking.id())).isEmpty();

        delete(loan.id(), created.id());
        assertThat(list(loan.id())).isEmpty();
        assertThat(transactions(loan.id())).isEmpty();
        assertThat(balance(loan.id())).isEqualByComparingTo("-10000.00");
        delete(loan.id(), created.id()); // idempotent
    }

    @Test
    void pendingPaymentMovesBalancesOnlyOncePosted() {
        AccountResponse loan = createLoan("10000.00");
        AccountResponse checking = createChecking("Checking", "2000.00");

        LoanPaymentResponse pending = create(loan.id(),
                new LoanPaymentRequest(DAY, null, PENDING, new BigDecimal("600.00"), new BigDecimal("100.00"),
                        checking.id(), null));
        assertThat(pending.status()).isEqualTo(PENDING);
        assertThat(balance(checking.id())).isEqualByComparingTo("2000.00");
        assertThat(balance(loan.id())).isEqualByComparingTo("-10000.00");
        assertThat(account(loan.id()).pendingTotal()).isEqualByComparingTo("500.00");
        assertThat(account(loan.id()).loanPrincipalPaid()).isEqualByComparingTo("0");
        // The history counts it already.
        assertThat(pending.remaining()).isEqualByComparingTo("9500.00");

        update(loan.id(), pending.id(), new LoanPaymentRequest(DAY, DAY.plusDays(2), POSTED,
                new BigDecimal("600.00"), new BigDecimal("100.00"), checking.id(), null));
        assertThat(balance(checking.id())).isEqualByComparingTo("1400.00");
        assertThat(balance(loan.id())).isEqualByComparingTo("-9500.00");
        assertThat(account(loan.id()).loanPrincipalPaid()).isEqualByComparingTo("500.00");
    }

    @Test
    void partsCannotBeChangedThroughTheTransactionAndTransferEndpoints() {
        AccountResponse loan = createLoan("10000.00");
        AccountResponse checking = createChecking("Checking", "2000.00");
        LoanPaymentResponse payment = create(loan.id(), request(DAY, "600.00", "100.00", checking.id(), null));
        TransactionResponse interestPart = transactions(loan.id()).stream()
                .filter(t -> t.transferId() == null).findFirst().orElseThrow();

        assertThatThrownBy(() -> client.put()
                .uri(base() + "/api/transactions/" + interestPart.id())
                .contentType(MediaType.APPLICATION_JSON)
                .header(HttpHeaders.AUTHORIZATION, bearer())
                .body(new TransactionRequest(loan.id(), null, DAY, DAY, new BigDecimal("-1.00"), "USD", null, null,
                        POSTED, null))
                .retrieve()
                .toBodilessEntity())
                .isInstanceOf(HttpClientErrorException.Conflict.class);
        assertThatThrownBy(() -> deleteUri("/api/transactions/" + interestPart.id()))
                .isInstanceOf(HttpClientErrorException.Conflict.class);
        assertThatThrownBy(() -> client.put()
                .uri(base() + "/api/transfers/" + payment.transferId())
                .contentType(MediaType.APPLICATION_JSON)
                .header(HttpHeaders.AUTHORIZATION, bearer())
                .body(new TransferRequest(checking.id(), loan.id(), new BigDecimal("1.00"), DAY, DAY, null, POSTED))
                .retrieve()
                .toBodilessEntity())
                .isInstanceOf(HttpClientErrorException.Conflict.class);
        assertThatThrownBy(() -> deleteUri("/api/transfers/" + payment.transferId()))
                .isInstanceOf(HttpClientErrorException.Conflict.class);

        assertThat(balance(loan.id())).isEqualByComparingTo("-9500.00");
        assertThat(transactions(loan.id())).hasSize(2);
    }

    @Test
    void plainTransactionsAndTransfersCannotTouchALoan() {
        AccountResponse loan = createLoan("10000.00");
        AccountResponse checking = createChecking("Checking", "2000.00");

        assertThatThrownBy(() -> client.post()
                .uri(base() + "/api/transactions")
                .contentType(MediaType.APPLICATION_JSON)
                .header(HttpHeaders.AUTHORIZATION, bearer())
                .body(new TransactionRequest(loan.id(), null, DAY, DAY, new BigDecimal("-25.00"), "USD", "Late fee",
                        null, POSTED, null))
                .retrieve()
                .toBodilessEntity())
                .isInstanceOf(HttpClientErrorException.BadRequest.class);
        for (TransferRequest transfer : List.of(
                new TransferRequest(checking.id(), loan.id(), new BigDecimal("100.00"), DAY, DAY, null, POSTED),
                new TransferRequest(loan.id(), checking.id(), new BigDecimal("100.00"), DAY, DAY, null, POSTED))) {
            assertThatThrownBy(() -> client.post()
                    .uri(base() + "/api/transfers")
                    .contentType(MediaType.APPLICATION_JSON)
                    .header(HttpHeaders.AUTHORIZATION, bearer())
                    .body(transfer)
                    .retrieve()
                    .toBodilessEntity())
                    .isInstanceOf(HttpClientErrorException.BadRequest.class);
        }

        assertThat(balance(loan.id())).isEqualByComparingTo("-10000.00");
        assertThat(balance(checking.id())).isEqualByComparingTo("2000.00");
        assertThat(transactions(loan.id())).isEmpty();
    }

    @Test
    void anotherUserCannotSeeOrChangeTheLoan() {
        AccountResponse loan = createLoan("10000.00");
        LoanPaymentResponse payment = create(loan.id(), request(DAY, "600.00", "100.00", null, null));
        AccountResponse ownChecking = createChecking("Checking", "100.00");
        String owner = token;
        token = loginAndGetToken();
        AccountResponse otherLoan = createLoan("5000.00");

        assertThatThrownBy(() -> list(loan.id())).isInstanceOf(HttpClientErrorException.NotFound.class);
        assertThatThrownBy(() -> create(loan.id(), request(DAY, "1.00", "0.00", null, null)))
                .isInstanceOf(HttpClientErrorException.NotFound.class);
        assertThatThrownBy(() -> update(loan.id(), payment.id(), request(DAY, "1.00", "0.00", null, null)))
                .isInstanceOf(HttpClientErrorException.NotFound.class);
        assertThatThrownBy(() -> create(otherLoan.id(), request(DAY, "1.00", "0.00", ownChecking.id(), null)))
                .isInstanceOf(HttpClientErrorException.NotFound.class);
        delete(loan.id(), payment.id()); // 204, no-op

        token = owner;
        assertThat(list(loan.id())).hasSize(1);
        assertThat(balance(loan.id())).isEqualByComparingTo("-9500.00");
    }

    @Test
    void invalidPaymentsAreRejected() {
        AccountResponse loan = createLoan("1000.00");
        AccountResponse checking = createChecking("Checking", "0.00");

        assertBadRequest(loan.id(), request(DAY, "10.00", "10.01", null, null)); // interest > total
        assertBadRequest(loan.id(), request(DAY, "-10.00", "0.00", null, null));
        assertBadRequest(loan.id(), request(DAY, "10.00", "-1.00", null, null));
        assertBadRequest(loan.id(), request(DAY, "10.001", "0.00", null, null));
        assertBadRequest(loan.id(), request(START.minusDays(1), "10.00", "0.00", null, null));
        assertBadRequest(loan.id(), request(DAY, "1000.01", "0.00", null, null)); // principal > loan amount
        assertBadRequest(checking.id(), request(DAY, "10.00", "0.00", null, null)); // not a loan
        AccountResponse otherLoan = createLoan("500.00");
        assertBadRequest(loan.id(), request(DAY, "10.00", "0.00", otherLoan.id(), null)); // paid from a loan
        assertThat(balance(otherLoan.id())).isEqualByComparingTo("-500.00");
        assertThat(list(loan.id())).isEmpty();

        create(loan.id(), request(DAY, "1000.00", "0.00", null, null)); // pays it off
        assertBadRequest(loan.id(), request(DAY, "0.02", "0.01", null, null));
        assertThat(balance(loan.id())).isEqualByComparingTo("0.00");
    }

    @Test
    void deletingThePayingAccountLeavesAPaymentThatCanOnlyBeDeleted() {
        AccountResponse loan = createLoan("10000.00");
        AccountResponse checking = createChecking("Checking", "2000.00");
        LoanPaymentResponse payment = create(loan.id(), request(DAY, "600.00", "100.00", checking.id(), null));
        deleteUri("/api/accounts/" + checking.id());

        assertThat(list(loan.id())).singleElement().satisfies(r -> {
            assertThat(r.incomplete()).isTrue();
            assertThat(r.fromAccountId()).isNull();
        });
        assertThatThrownBy(() -> update(loan.id(), payment.id(), request(DAY, "600.00", "100.00", null, null)))
                .isInstanceOf(HttpClientErrorException.Conflict.class);

        delete(loan.id(), payment.id());
        assertThat(balance(loan.id())).isEqualByComparingTo("-10000.00");
        assertThat(transactions(loan.id())).isEmpty();
    }

    @Test
    void deletingTheLoanLeavesTheOutgoingLegAsAnIncompleteTransfer() {
        AccountResponse loan = createLoan("10000.00");
        AccountResponse checking = createChecking("Checking", "2000.00");
        LoanPaymentResponse payment = create(loan.id(), request(DAY, "600.00", "100.00", checking.id(), null));
        deleteUri("/api/accounts/" + loan.id());

        assertThat(transactions(checking.id())).singleElement().satisfies(t -> {
            assertThat(t.loanPaymentId()).isNull();
            assertThat(t.transferId()).isEqualTo(payment.transferId());
            assertThat(t.counterpartAccountId()).isNull();
        });
        deleteUri("/api/transfers/" + payment.transferId());
        assertThat(balance(checking.id())).isEqualByComparingTo("2000.00");
    }

    @Test
    void loanAccountRulesAreEnforced() {
        assertThatThrownBy(() -> postAccount(new AccountRequest("Car", AccountType.LOAN, "USD", null, null, null,
                null, null, START, null)))
                .isInstanceOf(HttpClientErrorException.BadRequest.class);
        assertThatThrownBy(() -> postAccount(new AccountRequest("Car", AccountType.LOAN, "USD", null, null, null,
                null, new BigDecimal("-1.00"), START, null)))
                .isInstanceOf(HttpClientErrorException.BadRequest.class);

        AccountResponse checking = createChecking("Checking", "0.00");
        assertThatThrownBy(() -> patchAccount(checking.id(),
                new AccountPatchRequest(null, AccountType.LOAN, null, null, null, null, null,
                        new BigDecimal("100.00"), START, null)))
                .isInstanceOf(HttpClientErrorException.BadRequest.class);

        AccountResponse loan = createLoan("10000.00");
        create(loan.id(), request(DAY, "3000.00", "0.00", null, null));
        AccountResponse patched = patchAccount(loan.id(), new AccountPatchRequest(null, null, null, null, null, 16,
                null, new BigDecimal("12000.00"), null, new BigDecimal("545.86")));
        assertThat(patched.currentBalance()).isEqualByComparingTo("-9000.00");
        assertThat(patched.loanAmount()).isEqualByComparingTo("12000.00");
        assertThat(patched.paymentDueDay()).isEqualTo(16);
        assertThat(patched.monthlyPayment()).isEqualByComparingTo("545.86");
        assertThat(list(loan.id()).getFirst().remaining()).isEqualByComparingTo("9000.00");
        assertThatThrownBy(() -> patchAccount(loan.id(), new AccountPatchRequest(null, null, null, null, null, null,
                null, new BigDecimal("2999.99"), null, null)))
                .isInstanceOf(HttpClientErrorException.BadRequest.class);

        // The first payment is on DAY: the start date may move up to it, not past it.
        assertThatThrownBy(() -> patchAccount(loan.id(), new AccountPatchRequest(null, null, null, null, null, null,
                null, null, DAY.plusDays(1), null)))
                .isInstanceOf(HttpClientErrorException.BadRequest.class);
        assertThat(patchAccount(loan.id(), new AccountPatchRequest(null, null, null, null, null, null, null, null,
                DAY, null)).loanStartDate()).isEqualTo(DAY);
        update(loan.id(), list(loan.id()).getFirst().id(), request(DAY, "3000.00", "0.00", null, null));
    }

    // --- helpers ---

    private static LoanPaymentRequest request(LocalDate date, String total, String interest, UUID from,
                                              UUID category) {
        return new LoanPaymentRequest(date, date, POSTED, new BigDecimal(total), new BigDecimal(interest), from,
                category);
    }

    private void assertBadRequest(UUID accountId, LoanPaymentRequest request) {
        assertThatThrownBy(() -> create(accountId, request))
                .as("%s", request)
                .isInstanceOf(HttpClientErrorException.BadRequest.class);
    }

    private String base() {
        return "http://localhost:" + port;
    }

    private String bearer() {
        return "Bearer " + token;
    }

    private String loginAndGetToken() {
        String email = "loan-" + UUID.randomUUID() + "@example.com";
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

    private AccountResponse createLoan(String amount) {
        return postAccount(new AccountRequest("Car " + UUID.randomUUID(), AccountType.LOAN, "USD", null, null, null,
                null, new BigDecimal(amount), START, null));
    }

    private AccountResponse createChecking(String name, String balance) {
        return postAccount(new AccountRequest(name, AccountType.CHECKING, "USD", null, new BigDecimal(balance), null,
                null));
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

    private AccountResponse patchAccount(UUID id, AccountPatchRequest request) {
        return client.patch()
                .uri(base() + "/api/accounts/" + id)
                .contentType(MediaType.APPLICATION_JSON)
                .header(HttpHeaders.AUTHORIZATION, bearer())
                .body(request)
                .retrieve()
                .body(AccountResponse.class);
    }

    private CategoryResponse createCategory(String name) {
        return client.post()
                .uri(base() + "/api/categories")
                .contentType(MediaType.APPLICATION_JSON)
                .header(HttpHeaders.AUTHORIZATION, bearer())
                .body(new CategoryRequest(name, null, null))
                .retrieve()
                .body(CategoryResponse.class);
    }

    private AccountResponse account(UUID id) {
        return client.get()
                .uri(base() + "/api/accounts/" + id)
                .header(HttpHeaders.AUTHORIZATION, bearer())
                .retrieve()
                .body(AccountResponse.class);
    }

    private List<AccountResponse> accounts() {
        return client.get()
                .uri(base() + "/api/accounts")
                .header(HttpHeaders.AUTHORIZATION, bearer())
                .retrieve()
                .body(new ParameterizedTypeReference<List<AccountResponse>>() {
                });
    }

    private BigDecimal balance(UUID id) {
        return account(id).currentBalance();
    }

    private List<TransactionResponse> transactions(UUID accountId) {
        return client.get()
                .uri(base() + "/api/transactions?size=50&accountId=" + accountId)
                .header(HttpHeaders.AUTHORIZATION, bearer())
                .retrieve()
                .body(PageResponse.class)
                .content();
    }

    private List<LoanPaymentResponse> list(UUID loanId) {
        return client.get()
                .uri(base() + "/api/accounts/" + loanId + "/loan-payments")
                .header(HttpHeaders.AUTHORIZATION, bearer())
                .retrieve()
                .body(new ParameterizedTypeReference<List<LoanPaymentResponse>>() {
                });
    }

    private LoanPaymentResponse create(UUID loanId, LoanPaymentRequest request) {
        return client.post()
                .uri(base() + "/api/accounts/" + loanId + "/loan-payments")
                .contentType(MediaType.APPLICATION_JSON)
                .header(HttpHeaders.AUTHORIZATION, bearer())
                .body(request)
                .retrieve()
                .body(LoanPaymentResponse.class);
    }

    private LoanPaymentResponse update(UUID loanId, UUID id, LoanPaymentRequest request) {
        return client.put()
                .uri(base() + "/api/accounts/" + loanId + "/loan-payments/" + id)
                .contentType(MediaType.APPLICATION_JSON)
                .header(HttpHeaders.AUTHORIZATION, bearer())
                .body(request)
                .retrieve()
                .body(LoanPaymentResponse.class);
    }

    private void delete(UUID loanId, UUID id) {
        deleteUri("/api/accounts/" + loanId + "/loan-payments/" + id);
    }

    private void deleteUri(String path) {
        client.delete()
                .uri(base() + path)
                .header(HttpHeaders.AUTHORIZATION, bearer())
                .retrieve()
                .toBodilessEntity();
    }
}
