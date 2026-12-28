package com.github.aliandr13.zenmo.integration;

import com.github.aliandr13.zenmo.account.AccountType;
import com.github.aliandr13.zenmo.account.dto.AccountPatchRequest;
import com.github.aliandr13.zenmo.account.dto.AccountRequest;
import com.github.aliandr13.zenmo.account.dto.AccountResponse;
import com.github.aliandr13.zenmo.auth.dto.LoginRequest;
import com.github.aliandr13.zenmo.auth.dto.RegisterRequest;
import com.github.aliandr13.zenmo.auth.dto.TokensResponse;
import com.github.aliandr13.zenmo.support.PostgresTestcontainer;
import com.github.aliandr13.zenmo.transaction.TransactionStatus;
import com.github.aliandr13.zenmo.transaction.dto.TransactionRequest;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.boot.testcontainers.context.ImportTestcontainers;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.RestClient;
import static com.github.aliandr13.zenmo.account.AccountType.CASH;
import static com.github.aliandr13.zenmo.account.AccountType.CHECKING;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ImportTestcontainers(PostgresTestcontainer.class)
class AccountControllerIT {

    @LocalServerPort
    private int port;

    private String base() {
        return "http://localhost:" + port;
    }

    private String loginAndGetToken() {
        String email = "acc-" + UUID.randomUUID() + "@example.com";
        RestClient client = IntegrationTestRestClient.create();
        client.post()
                .uri(base() + "/api/auth/register")
                .contentType(MediaType.APPLICATION_JSON)
                .body(new RegisterRequest(email, "password123"))
                .retrieve()
                .toBodilessEntity();
        TokensResponse tokens = client.post()
                .uri(base() + "/api/auth/login")
                .contentType(MediaType.APPLICATION_JSON)
                .body(new LoginRequest(email, "password123"))
                .retrieve()
                .body(TokensResponse.class);
        return tokens.accessToken();
    }

    @Test
    void createAndListAccounts() {
        String token = loginAndGetToken();
        RestClient client = IntegrationTestRestClient.create();

        // CREATE account
        AccountRequest create =
                new AccountRequest("Main Checking", CHECKING, "USD", null, null, null, null);
        AccountResponse created = client.post()
                .uri(base() + "/api/accounts")
                .contentType(MediaType.APPLICATION_JSON)
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                .body(create)
                .retrieve()
                .body(AccountResponse.class);

        assertThat(created).isNotNull();
        assertThat(created.id()).isNotNull();
        assertThat(created.name()).isEqualTo("Main Checking");
        assertThat(created.type()).isEqualTo(CHECKING);
        assertThat(created.currency()).isEqualTo("USD");
        assertThat(created.archived()).isFalse();

        // GET all accounts
        List<AccountResponse> list = client.get()
                .uri(base() + "/api/accounts")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                .retrieve()
                .body(new ParameterizedTypeReference<List<AccountResponse>>() {
                });

        assertThat(list).hasSize(1);
        assertThat(list.getFirst().id()).isEqualTo(created.id());

        // PATCH account: only the name; everything else keeps its stored value
        AccountPatchRequest update = rename("Renamed Checking");
        AccountResponse updated = client.patch()
                .uri(base() + "/api/accounts/" + created.id())
                .contentType(MediaType.APPLICATION_JSON)
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                .body(update)
                .retrieve()
                .body(AccountResponse.class);

        assertThat(updated.name()).isEqualTo("Renamed Checking");
        assertThat(updated.type()).isEqualTo(CHECKING);
        assertThat(updated.currency()).isEqualTo(created.currency());
        assertThat(updated.currentBalance()).isEqualByComparingTo(created.currentBalance());
        assertThat(updated.statementBalance()).isEqualByComparingTo(created.statementBalance());

        AccountResponse fetched = client.get()
                .uri(base() + "/api/accounts/" + created.id())
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                .retrieve()
                .body(AccountResponse.class);
        assertThat(fetched.name()).isEqualTo("Renamed Checking");

        // DELETE ACCOUNT
        client.delete()
                .uri(base() + "/api/accounts/" + created.id())
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                .retrieve()
                .toBodilessEntity();

        // GET all accounts
        list = client.get()
                .uri(base() + "/api/accounts")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                .retrieve()
                .body(new ParameterizedTypeReference<>() {
                });

        assertThat(list).isEmpty();
    }

    @Test
    void currencyIsTrimmedAndStoredInCapitals() {
        String token = loginAndGetToken();
        RestClient client = IntegrationTestRestClient.create();
        // Raw JSON: the request records would already convert the currency here, in the test.
        AccountResponse created = client.post()
                .uri(base() + "/api/accounts")
                .contentType(MediaType.APPLICATION_JSON)
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                .body(Map.of("name", "Wallet", "type", "CASH", "currency", " usd "))
                .retrieve()
                .body(AccountResponse.class);
        assertThat(created.currency()).isEqualTo("USD");
        assertThat(get(token, created.id()).currency()).isEqualTo("USD");

        client.patch()
                .uri(base() + "/api/accounts/" + created.id())
                .contentType(MediaType.APPLICATION_JSON)
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                .body(Map.of("currency", " eur "))
                .retrieve()
                .toBodilessEntity();
        assertThat(get(token, created.id()).currency()).isEqualTo("EUR");
    }

    private AccountResponse create(String token, AccountRequest request) {
        return IntegrationTestRestClient.create().post()
                .uri(base() + "/api/accounts")
                .contentType(MediaType.APPLICATION_JSON)
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                .body(request)
                .retrieve()
                .body(AccountResponse.class);
    }

    private int delete(String token, UUID id) {
        return IntegrationTestRestClient.create().delete()
                .uri(base() + "/api/accounts/" + id)
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                .retrieve()
                .toBodilessEntity()
                .getStatusCode()
                .value();
    }

    private AccountResponse get(String token, UUID id) {
        return IntegrationTestRestClient.create().get()
                .uri(base() + "/api/accounts/" + id)
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                .retrieve()
                .body(AccountResponse.class);
    }

    private static AccountRequest request(String name, AccountType type) {
        return new AccountRequest(name, type, "USD", null, null, null, null);
    }

    private static AccountPatchRequest rename(String name) {
        return new AccountPatchRequest(name, null, null, null, null, null, null);
    }

    private static void assertConflict(Throwable e) {
        assertThat(e).isInstanceOf(HttpClientErrorException.Conflict.class);
        assertThat(((HttpClientErrorException) e).getResponseBodyAsString())
                .contains("Account with this name and type already exists");
    }

    @Test
    void duplicateNameAndTypeIsRejectedWith409OnCreateAndUpdate() {
        String token = loginAndGetToken();
        create(token, request("Wallet", CHECKING));
        AccountResponse cash = create(token, request("Wallet", CASH));

        assertThatThrownBy(() -> create(token, request("Wallet", CHECKING)))
                .satisfies(AccountControllerIT::assertConflict);
        assertThatThrownBy(() -> update(token, cash.id(),
                new AccountPatchRequest(null, CHECKING, null, null, null, null, null)))
                .satisfies(AccountControllerIT::assertConflict);
        assertThat(get(token, cash.id()).type()).isEqualTo(CASH);
    }

    @Test
    void nameDifferingOnlyInCaseOrSpacesIsADuplicate() {
        String token = loginAndGetToken();
        create(token, request("Visa", CHECKING));

        assertThatThrownBy(() -> create(token, request("Visa ", CHECKING)))
                .satisfies(AccountControllerIT::assertConflict);
        assertThatThrownBy(() -> create(token, request("  vISA", CHECKING)))
                .satisfies(AccountControllerIT::assertConflict);
        assertThat(create(token, request(" Visa ", CASH)).name()).isEqualTo("Visa");
    }

    @Test
    void deleteIsIdempotent() {
        String token = loginAndGetToken();
        AccountResponse own = create(token, request("Main", CHECKING));

        assertThat(delete(token, own.id())).isEqualTo(204);
        assertThat(delete(token, own.id())).isEqualTo(204);
        assertThat(delete(token, UUID.randomUUID())).isEqualTo(204);
        assertThatThrownBy(() -> get(token, own.id())).isInstanceOf(HttpClientErrorException.NotFound.class);
    }

    @Test
    void deleteOfAnotherUsersAccountReturns204AndKeepsIt() {
        String ownerToken = loginAndGetToken();
        AccountResponse foreign = create(ownerToken, request("Main", CHECKING));
        String otherToken = loginAndGetToken();

        assertThat(delete(otherToken, foreign.id())).isEqualTo(204);

        assertThat(get(ownerToken, foreign.id()).name()).isEqualTo("Main");
    }

    @Test
    void updateOfADeletedAccountReturns404() {
        String token = loginAndGetToken();
        AccountResponse own = create(token, request("Main", CHECKING));
        delete(token, own.id());

        assertThatThrownBy(() -> update(token, own.id(), rename("Renamed")))
                .isInstanceOf(HttpClientErrorException.NotFound.class);
    }

    @Test
    void nameThatIsEmptyAfterTrimIsRejectedWith400() {
        String token = loginAndGetToken();
        AccountResponse own = create(token, request("Main", CHECKING));

        assertThatThrownBy(() -> update(token, own.id(), rename("   ")))
                .isInstanceOf(HttpClientErrorException.BadRequest.class);
        assertThatThrownBy(() -> update(token, own.id(), rename("\u001F")))
                .isInstanceOf(HttpClientErrorException.BadRequest.class);
        assertThat(get(token, own.id()).name()).isEqualTo("Main");
    }

    @Test
    void currencyThatIsNotThreeLettersIsRejectedWith400() {
        String token = loginAndGetToken();
        AccountResponse own = create(token, request("Main", CHECKING));

        for (String currency : List.of("   ", "U$D", "US", "USDX")) {
            assertThatThrownBy(() -> update(token, own.id(),
                    new AccountPatchRequest(null, null, currency, null, null, null, null)))
                    .isInstanceOf(HttpClientErrorException.BadRequest.class);
            assertThatThrownBy(() -> create(token,
                    new AccountRequest("Other", CHECKING, currency, null, null, null, null)))
                    .isInstanceOf(HttpClientErrorException.BadRequest.class);
        }
        assertThat(get(token, own.id()).currency()).isEqualTo("USD");
    }

    @Test
    void putIsNotAllowed() {
        String token = loginAndGetToken();
        AccountResponse own = create(token, request("Main", CHECKING));

        assertThatThrownBy(() -> IntegrationTestRestClient.create().put()
                .uri(base() + "/api/accounts/" + own.id())
                .contentType(MediaType.APPLICATION_JSON)
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                .body(request("Renamed", CHECKING))
                .retrieve()
                .toBodilessEntity())
                .isInstanceOfSatisfying(HttpClientErrorException.class, e -> {
                    assertThat(e.getStatusCode().value()).isEqualTo(405);
                    assertThat(e.getResponseHeaders().getFirst(HttpHeaders.ALLOW)).contains("PATCH");
                });
        assertThat(get(token, own.id()).name()).isEqualTo("Main");
    }

    /**
     * ZEN-045/047: an account PATCH without a balance must not overwrite balance changes of POSTED transactions created
     * at the same moment. Each rename uses a new name, so every PATCH really writes.
     */
    @Test
    void concurrentUpdatesDoNotLoseBalanceChangesOfPostedTransactions() throws Exception {
        String token = loginAndGetToken();
        AccountResponse account = create(token,
                new AccountRequest("Checking", CHECKING, "USD", null, new BigDecimal("1000.00"), null, null));
        TransactionRequest purchase = new TransactionRequest(account.id(), null, LocalDate.now(), LocalDate.now(),
                new BigDecimal("-10.00"), "USD", null, null, TransactionStatus.POSTED, null);
        int pairs = 20;

        List<Runnable> calls = new ArrayList<>();
        for (int i = 0; i < pairs; i++) {
            AccountPatchRequest rename = rename("Checking " + i);
            calls.add(() -> update(token, account.id(), rename));
            calls.add(() -> createTransaction(token, purchase));
        }
        runConcurrently(calls);

        assertThat(get(token, account.id()).currentBalance())
                .isEqualByComparingTo(new BigDecimal("1000.00").subtract(new BigDecimal("10.00").multiply(
                        BigDecimal.valueOf(pairs))));
    }

    private AccountResponse update(String token, UUID id, AccountPatchRequest request) {
        return IntegrationTestRestClient.create().patch()
                .uri(base() + "/api/accounts/" + id)
                .contentType(MediaType.APPLICATION_JSON)
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                .body(request)
                .retrieve()
                .body(AccountResponse.class);
    }

    private void createTransaction(String token, TransactionRequest request) {
        IntegrationTestRestClient.create().post()
                .uri(base() + "/api/transactions")
                .contentType(MediaType.APPLICATION_JSON)
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                .body(request)
                .retrieve()
                .toBodilessEntity();
    }

    /** Starts all {@code calls} at the same moment and waits for them; any failed call fails the test. */
    private static void runConcurrently(List<Runnable> calls) throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(calls.size());
        try {
            CountDownLatch start = new CountDownLatch(1);
            List<Future<?>> results = new ArrayList<>();
            for (Runnable call : calls) {
                results.add(pool.submit(() -> {
                    start.await();
                    call.run();
                    return null;
                }));
            }
            start.countDown();
            for (Future<?> r : results) {
                r.get(30, TimeUnit.SECONDS);
            }
        } finally {
            pool.shutdownNow();
        }
    }
}
