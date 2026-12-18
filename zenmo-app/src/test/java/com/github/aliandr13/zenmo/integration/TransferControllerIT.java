package com.github.aliandr13.zenmo.integration;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.github.aliandr13.zenmo.account.AccountType;
import com.github.aliandr13.zenmo.account.dto.AccountRequest;
import com.github.aliandr13.zenmo.account.dto.AccountResponse;
import com.github.aliandr13.zenmo.auth.dto.LoginRequest;
import com.github.aliandr13.zenmo.auth.dto.RegisterRequest;
import com.github.aliandr13.zenmo.auth.dto.TokensResponse;
import com.github.aliandr13.zenmo.support.PostgresTestcontainer;
import com.github.aliandr13.zenmo.transaction.TransactionStatus;
import com.github.aliandr13.zenmo.transaction.dto.TransactionRequest;
import com.github.aliandr13.zenmo.transaction.dto.TransactionResponse;
import com.github.aliandr13.zenmo.transfer.dto.TransferRequest;
import com.github.aliandr13.zenmo.transfer.dto.TransferResponse;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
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
import static com.github.aliandr13.zenmo.account.AccountType.CHECKING;
import static com.github.aliandr13.zenmo.account.AccountType.CREDIT;
import static com.github.aliandr13.zenmo.account.AccountType.SAVINGS;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ImportTestcontainers(PostgresTestcontainer.class)
class TransferControllerIT {

    private static final LocalDate DAY = LocalDate.of(2026, 12, 1);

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
    void postedTransferMovesBothBalancesAndShowsLegsInList() {
        AccountResponse checking = createAccount("Checking", CHECKING, "USD", "1000.00");
        AccountResponse card = createCard("Visa", "-300.00");

        TransferResponse created = createTransfer(
                new TransferRequest(checking.id(), card.id(), new BigDecimal("200.00"), DAY, DAY, "Card payment",
                        TransactionStatus.POSTED));

        assertThat(created.fromAccountId()).isEqualTo(checking.id());
        assertThat(created.toAccountId()).isEqualTo(card.id());
        assertThat(created.amount()).isEqualByComparingTo("200.00");
        assertThat(created.currency()).isEqualTo("USD");
        assertThat(balance(checking.id())).isEqualByComparingTo("800.00");
        assertThat(balance(card.id())).isEqualByComparingTo("-100.00");

        PageResponse page = client.get()
                .uri(base() + "/api/transactions?size=10")
                .header(HttpHeaders.AUTHORIZATION, bearer())
                .retrieve()
                .body(new ParameterizedTypeReference<PageResponse>() {
                });
        assertThat(page.totalElements()).isEqualTo(2);
        TransactionResponse out = page.content().stream()
                .filter(t -> t.id().equals(created.outTransactionId())).findFirst().orElseThrow();
        TransactionResponse in = page.content().stream()
                .filter(t -> t.id().equals(created.inTransactionId())).findFirst().orElseThrow();
        assertThat(out.transferId()).isEqualTo(created.id());
        assertThat(out.accountId()).isEqualTo(checking.id());
        assertThat(out.counterpartAccountId()).isEqualTo(card.id());
        assertThat(out.amount()).isEqualByComparingTo("-200.00");
        assertThat(in.counterpartAccountId()).isEqualTo(checking.id());
        assertThat(in.amount()).isEqualByComparingTo("200.00");

        PageResponse cardPage = client.get()
                .uri(base() + "/api/transactions?accountId=" + card.id())
                .header(HttpHeaders.AUTHORIZATION, bearer())
                .retrieve()
                .body(new ParameterizedTypeReference<PageResponse>() {
                });
        assertThat(cardPage.content()).extracting(TransactionResponse::id).containsExactly(in.id());

        PageResponse datePage = client.get()
                .uri(base() + "/api/transactions?fromDate=" + DAY + "&toDate=" + DAY + "&size=1")
                .header(HttpHeaders.AUTHORIZATION, bearer())
                .retrieve()
                .body(new ParameterizedTypeReference<PageResponse>() {
                });
        assertThat(datePage.totalElements()).isEqualTo(2);
        assertThat(datePage.content()).hasSize(1);
        assertThat(datePage.content().getFirst().counterpartAccountId()).isNotNull();

        TransactionResponse outById = client.get()
                .uri(base() + "/api/transactions/" + created.outTransactionId())
                .header(HttpHeaders.AUTHORIZATION, bearer())
                .retrieve()
                .body(TransactionResponse.class);
        assertThat(outById.transferId()).isEqualTo(created.id());
        assertThat(outById.counterpartAccountId()).isEqualTo(card.id());

        TransferResponse gotten = client.get()
                .uri(base() + "/api/transfers/" + created.id())
                .header(HttpHeaders.AUTHORIZATION, bearer())
                .retrieve()
                .body(TransferResponse.class);
        assertThat(gotten).isEqualTo(created);
    }

    @Test
    void pagingReturnsEveryRowOnceAndKeepsTransferLegsTogether() {
        AccountResponse checking = createAccount("Checking", CHECKING, "USD", "1000.00");
        AccountResponse savings = createAccount("Savings", SAVINGS, "USD", "0.00");
        List<TransferResponse> transfers = new ArrayList<>();
        for (int i = 0; i < 3; i++) {
            transfers.add(createTransfer(new TransferRequest(checking.id(), savings.id(),
                    new BigDecimal("1.00"), DAY, DAY, null, TransactionStatus.POSTED)));
        }

        List<TransactionResponse> rows = new ArrayList<>();
        for (int p = 0; p < 6; p++) {
            rows.addAll(client.get()
                    .uri(base() + "/api/transactions?size=1&page=" + p)
                    .header(HttpHeaders.AUTHORIZATION, bearer())
                    .retrieve()
                    .body(new ParameterizedTypeReference<PageResponse>() {
                    })
                    .content());
        }

        assertThat(rows).extracting(TransactionResponse::id).doesNotHaveDuplicates().hasSize(6);
        for (int i = 0; i < rows.size(); i += 2) {
            assertThat(rows.get(i).transferId()).isEqualTo(rows.get(i + 1).transferId());
        }
        assertThat(rows).extracting(TransactionResponse::transferId)
                .containsAll(transfers.stream().map(TransferResponse::id).toList());
    }

    @Test
    void updateAndDeleteReconcileBalances() {
        AccountResponse checking = createAccount("Checking", CHECKING, "USD", "1000.00");
        AccountResponse savings = createAccount("Savings", SAVINGS, "USD", "0.00");
        TransferResponse created = createTransfer(new TransferRequest(checking.id(), savings.id(),
                new BigDecimal("100.00"), DAY, null, null, TransactionStatus.PENDING));
        assertThat(balance(checking.id())).isEqualByComparingTo("1000.00");

        TransferResponse updated = client.put()
                .uri(base() + "/api/transfers/" + created.id())
                .contentType(MediaType.APPLICATION_JSON)
                .header(HttpHeaders.AUTHORIZATION, bearer())
                .body(new TransferRequest(checking.id(), savings.id(), new BigDecimal("150.00"), DAY, DAY, null,
                        TransactionStatus.POSTED))
                .retrieve()
                .body(TransferResponse.class);
        assertThat(updated.status()).isEqualTo(TransactionStatus.POSTED);
        assertThat(balance(checking.id())).isEqualByComparingTo("850.00");
        assertThat(balance(savings.id())).isEqualByComparingTo("150.00");

        // Reverse the direction: savings -> checking.
        client.put()
                .uri(base() + "/api/transfers/" + created.id())
                .contentType(MediaType.APPLICATION_JSON)
                .header(HttpHeaders.AUTHORIZATION, bearer())
                .body(new TransferRequest(savings.id(), checking.id(), new BigDecimal("50.00"), DAY, DAY, null,
                        TransactionStatus.POSTED))
                .retrieve()
                .toBodilessEntity();
        assertThat(balance(checking.id())).isEqualByComparingTo("1050.00");
        assertThat(balance(savings.id())).isEqualByComparingTo("-50.00");

        deleteTransfer(created.id());
        assertThat(balance(checking.id())).isEqualByComparingTo("1000.00");
        assertThat(balance(savings.id())).isEqualByComparingTo("0.00");

        deleteTransfer(created.id()); // idempotent
        assertThatThrownBy(() -> client.get()
                .uri(base() + "/api/transfers/" + created.id())
                .header(HttpHeaders.AUTHORIZATION, bearer())
                .retrieve()
                .toBodilessEntity())
                .isInstanceOf(HttpClientErrorException.NotFound.class);
    }

    @Test
    void transferLegCannotBeEditedOrDeletedAsTransaction() {
        AccountResponse checking = createAccount("Checking", CHECKING, "USD", "1000.00");
        AccountResponse card = createCard("Visa", "0.00");
        TransferResponse created = createTransfer(new TransferRequest(checking.id(), card.id(),
                new BigDecimal("10.00"), DAY, DAY, null, TransactionStatus.POSTED));

        assertThatThrownBy(() -> client.put()
                .uri(base() + "/api/transactions/" + created.outTransactionId())
                .contentType(MediaType.APPLICATION_JSON)
                .header(HttpHeaders.AUTHORIZATION, bearer())
                .body(new TransactionRequest(checking.id(), null, DAY, DAY, new BigDecimal("-99.00"), "USD", null,
                        null, TransactionStatus.POSTED, null))
                .retrieve()
                .toBodilessEntity())
                .isInstanceOf(HttpClientErrorException.Conflict.class);
        assertThatThrownBy(() -> client.delete()
                .uri(base() + "/api/transactions/" + created.inTransactionId())
                .header(HttpHeaders.AUTHORIZATION, bearer())
                .retrieve()
                .toBodilessEntity())
                .isInstanceOf(HttpClientErrorException.Conflict.class);

        assertThat(balance(checking.id())).isEqualByComparingTo("990.00");
        assertThat(balance(card.id())).isEqualByComparingTo("10.00");
    }

    @Test
    void rejectsInvalidTransfers() {
        AccountResponse checking = createAccount("Checking", CHECKING, "USD", "1000.00");
        AccountResponse euro = createAccount("Euro", CHECKING, "EUR", "0.00");

        assertThatThrownBy(() -> createTransfer(new TransferRequest(checking.id(), checking.id(),
                BigDecimal.ONE, DAY, DAY, null, TransactionStatus.POSTED)))
                .isInstanceOf(HttpClientErrorException.BadRequest.class);
        assertThatThrownBy(() -> createTransfer(new TransferRequest(checking.id(), euro.id(),
                BigDecimal.ONE, DAY, DAY, null, TransactionStatus.POSTED)))
                .isInstanceOf(HttpClientErrorException.BadRequest.class);
        assertThatThrownBy(() -> createTransfer(new TransferRequest(checking.id(), euro.id(),
                new BigDecimal("-5.00"), DAY, DAY, null, TransactionStatus.POSTED)))
                .isInstanceOf(HttpClientErrorException.BadRequest.class);
        assertThatThrownBy(() -> createTransfer(new TransferRequest(checking.id(), UUID.randomUUID(),
                BigDecimal.ONE, DAY, DAY, null, TransactionStatus.POSTED)))
                .isInstanceOf(HttpClientErrorException.NotFound.class);

        // More than 2 decimals would be rounded in the legs but not in the balance update.
        AccountResponse savings = createAccount("Savings", SAVINGS, "USD", "0.00");
        for (String amount : List.of("0.005", "0.001", "1.999")) {
            assertThatThrownBy(() -> createTransfer(new TransferRequest(checking.id(), savings.id(),
                    new BigDecimal(amount), DAY, DAY, null, TransactionStatus.POSTED)))
                    .isInstanceOf(HttpClientErrorException.BadRequest.class);
        }
        assertThatThrownBy(() -> client.post()
                .uri(base() + "/api/transactions")
                .contentType(MediaType.APPLICATION_JSON)
                .header(HttpHeaders.AUTHORIZATION, bearer())
                .body(new TransactionRequest(checking.id(), null, DAY, DAY, new BigDecimal("-0.005"), "USD", null,
                        null, TransactionStatus.POSTED, null))
                .retrieve()
                .toBodilessEntity())
                .isInstanceOf(HttpClientErrorException.BadRequest.class);

        assertThat(balance(checking.id())).isEqualByComparingTo("1000.00");
        assertThat(balance(savings.id())).isEqualByComparingTo("0.00");
    }

    @Test
    void otherUserCannotReadChangeOrDeleteTransferNorUseItsAccounts() {
        AccountResponse checking = createAccount("Checking", CHECKING, "USD", "1000.00");
        AccountResponse card = createCard("Visa", "0.00");
        TransferResponse created = createTransfer(new TransferRequest(checking.id(), card.id(),
                new BigDecimal("10.00"), DAY, DAY, null, TransactionStatus.POSTED));
        String ownerToken = token;

        token = loginAndGetToken();
        AccountResponse otherChecking = createAccount("Other", CHECKING, "USD", "500.00");
        assertThatThrownBy(() -> client.get()
                .uri(base() + "/api/transfers/" + created.id())
                .header(HttpHeaders.AUTHORIZATION, bearer())
                .retrieve()
                .toBodilessEntity())
                .isInstanceOf(HttpClientErrorException.NotFound.class);
        // PUT with the other user's own accounts: the transfer isn't theirs.
        assertThatThrownBy(() -> updateTransfer(created.id(), new TransferRequest(otherChecking.id(), card.id(),
                new BigDecimal("999.00"), DAY, DAY, null, TransactionStatus.POSTED)))
                .isInstanceOf(HttpClientErrorException.NotFound.class);
        deleteTransfer(created.id()); // 204, but a no-op for another user
        // The owner's accounts as source or destination.
        assertThatThrownBy(() -> createTransfer(new TransferRequest(otherChecking.id(), card.id(),
                BigDecimal.ONE, DAY, DAY, null, TransactionStatus.POSTED)))
                .isInstanceOf(HttpClientErrorException.NotFound.class);
        assertThatThrownBy(() -> createTransfer(new TransferRequest(checking.id(), otherChecking.id(),
                BigDecimal.ONE, DAY, DAY, null, TransactionStatus.POSTED)))
                .isInstanceOf(HttpClientErrorException.NotFound.class);
        assertThat(balance(otherChecking.id())).isEqualByComparingTo("500.00");

        token = ownerToken;
        assertThat(getTransfer(created.id())).isEqualTo(created);
        assertThat(balance(checking.id())).isEqualByComparingTo("990.00");
        assertThat(balance(card.id())).isEqualByComparingTo("10.00");
    }

    @Test
    void pagingAcrossATransferOnAPageBoundaryReturnsEveryRowOnce() {
        AccountResponse checking = createAccount("Checking", CHECKING, "USD", "1000.00");
        AccountResponse savings = createAccount("Savings", SAVINGS, "USD", "0.00");
        // Created first, so (newest first) its two legs are rows 20 and 21: the boundary of pages 0 and 1.
        TransferResponse transfer = createTransfer(new TransferRequest(checking.id(), savings.id(),
                new BigDecimal("5.00"), DAY, DAY, null, TransactionStatus.POSTED));
        for (int i = 0; i < 19; i++) {
            createTransaction(new TransactionRequest(checking.id(), null, DAY, DAY, new BigDecimal("-1.00"), "USD",
                    "Coffee " + i, null, TransactionStatus.POSTED, null));
        }

        PageResponse page0 = listPage(0, 20);
        PageResponse page1 = listPage(1, 20);

        assertThat(page0.totalElements()).isEqualTo(21);
        assertThat(page0.content()).hasSize(20);
        assertThat(page1.content()).hasSize(1);
        List<UUID> ids = new ArrayList<>(page0.content().stream().map(TransactionResponse::id).toList());
        ids.addAll(page1.content().stream().map(TransactionResponse::id).toList());
        assertThat(ids).doesNotHaveDuplicates()
                .contains(transfer.outTransactionId(), transfer.inTransactionId());
        assertThat(page0.content().getLast().transferId()).isEqualTo(transfer.id());
        assertThat(page1.content().getFirst().transferId()).isEqualTo(transfer.id());
    }

    @Test
    void updateCanMoveTransferToOtherAccounts() {
        AccountResponse a = createAccount("A", CHECKING, "USD", "1000.00");
        AccountResponse b = createAccount("B", SAVINGS, "USD", "0.00");
        AccountResponse c = createCard("C", "-500.00");
        TransferResponse created = createTransfer(new TransferRequest(a.id(), b.id(),
                new BigDecimal("100.00"), DAY, DAY, null, TransactionStatus.POSTED));
        assertBalances(a, "900.00", b, "100.00", c, "-500.00");

        // A -> B becomes A -> C.
        TransferResponse toC = updateTransfer(created.id(), new TransferRequest(a.id(), c.id(),
                new BigDecimal("100.00"), DAY, DAY, null, TransactionStatus.POSTED));
        assertThat(toC.toAccountId()).isEqualTo(c.id());
        assertBalances(a, "900.00", b, "0.00", c, "-400.00");

        // A -> C becomes B -> A.
        TransferResponse reversed = updateTransfer(created.id(), new TransferRequest(b.id(), a.id(),
                new BigDecimal("100.00"), DAY, DAY, null, TransactionStatus.POSTED));
        assertThat(reversed.fromAccountId()).isEqualTo(b.id());
        assertThat(reversed.toAccountId()).isEqualTo(a.id());
        assertBalances(a, "1100.00", b, "-100.00", c, "-500.00");

        deleteTransfer(created.id());
        assertBalances(a, "1000.00", b, "0.00", c, "-500.00");
    }

    @Test
    void pendingPostedPendingRoundTripRestoresBalances() {
        AccountResponse checking = createAccount("Checking", CHECKING, "USD", "1000.00");
        AccountResponse card = createCard("Visa", "-300.00");
        TransferResponse created = createTransfer(new TransferRequest(checking.id(), card.id(),
                new BigDecimal("200.00"), DAY, null, null, TransactionStatus.PENDING));
        assertThat(balance(checking.id())).isEqualByComparingTo("1000.00");
        assertThat(balance(card.id())).isEqualByComparingTo("-300.00");

        TransferResponse posted = updateTransfer(created.id(), new TransferRequest(checking.id(), card.id(),
                new BigDecimal("200.00"), DAY, DAY.plusDays(2), null, TransactionStatus.POSTED));
        assertThat(posted.postDate()).isEqualTo(DAY.plusDays(2));
        assertThat(balance(checking.id())).isEqualByComparingTo("800.00");
        assertThat(balance(card.id())).isEqualByComparingTo("-100.00");

        TransferResponse pending = updateTransfer(created.id(), new TransferRequest(checking.id(), card.id(),
                new BigDecimal("200.00"), DAY, DAY.plusDays(2), null, TransactionStatus.PENDING));
        assertThat(pending.postDate()).isNull();
        assertThat(balance(checking.id())).isEqualByComparingTo("1000.00");
        assertThat(balance(card.id())).isEqualByComparingTo("-300.00");
    }

    @Test
    void deletingTheSourceAccountLeavesOnlyTheIncomingLeg() {
        AccountResponse checking = createAccount("Checking", CHECKING, "USD", "1000.00");
        AccountResponse card = createCard("Visa", "-300.00");
        TransferResponse created = createTransfer(new TransferRequest(checking.id(), card.id(),
                new BigDecimal("200.00"), DAY, DAY, null, TransactionStatus.POSTED));
        assertThat(balance(card.id())).isEqualByComparingTo("-100.00");

        client.delete()
                .uri(base() + "/api/accounts/" + checking.id())
                .header(HttpHeaders.AUTHORIZATION, bearer())
                .retrieve()
                .toBodilessEntity();

        TransferResponse orphan = getTransfer(created.id());
        assertThat(orphan.fromAccountId()).isNull();
        assertThat(orphan.outTransactionId()).isNull();
        assertThat(orphan.toAccountId()).isEqualTo(card.id());
        assertThat(orphan.inTransactionId()).isEqualTo(created.inTransactionId());
        assertThat(orphan.amount()).isEqualByComparingTo("200.00");

        AccountResponse other = createAccount("Other", CHECKING, "USD", "0.00");
        assertThatThrownBy(() -> updateTransfer(created.id(), new TransferRequest(other.id(), card.id(),
                new BigDecimal("200.00"), DAY, DAY, null, TransactionStatus.POSTED)))
                .isInstanceOf(HttpClientErrorException.Conflict.class);

        deleteTransfer(created.id());
        assertThat(balance(card.id())).isEqualByComparingTo("-300.00");
        assertThat(balance(other.id())).isEqualByComparingTo("0.00");
    }

    @Test
    void deletingAnAccountLeavesAnIncompleteTransferThatCanBeDeleted() {
        AccountResponse checking = createAccount("Checking", CHECKING, "USD", "1000.00");
        AccountResponse card = createCard("Visa", "0.00");
        TransferResponse created = createTransfer(new TransferRequest(checking.id(), card.id(),
                new BigDecimal("10.00"), DAY, DAY, null, TransactionStatus.POSTED));

        client.delete()
                .uri(base() + "/api/accounts/" + card.id())
                .header(HttpHeaders.AUTHORIZATION, bearer())
                .retrieve()
                .toBodilessEntity();

        TransferResponse orphan = client.get()
                .uri(base() + "/api/transfers/" + created.id())
                .header(HttpHeaders.AUTHORIZATION, bearer())
                .retrieve()
                .body(TransferResponse.class);
        assertThat(orphan.toAccountId()).isNull();
        assertThat(orphan.fromAccountId()).isEqualTo(checking.id());

        assertThatThrownBy(() -> client.put()
                .uri(base() + "/api/transfers/" + created.id())
                .contentType(MediaType.APPLICATION_JSON)
                .header(HttpHeaders.AUTHORIZATION, bearer())
                .body(new TransferRequest(checking.id(), card.id(), BigDecimal.ONE, DAY, DAY, null,
                        TransactionStatus.POSTED))
                .retrieve()
                .toBodilessEntity())
                .isInstanceOf(HttpClientErrorException.Conflict.class);

        deleteTransfer(created.id());
        assertThat(balance(checking.id())).isEqualByComparingTo("1000.00");
    }

    private String base() {
        return "http://localhost:" + port;
    }

    private String bearer() {
        return "Bearer " + token;
    }

    private String loginAndGetToken() {
        String email = "transfer-" + UUID.randomUUID() + "@example.com";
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

    private AccountResponse createAccount(String name, AccountType type, String currency, String balance) {
        return postAccount(new AccountRequest(name, type, currency, null, new BigDecimal(balance), null, null));
    }

    private AccountResponse createCard(String name, String balance) {
        return postAccount(new AccountRequest(name, CREDIT, "USD", new BigDecimal("5000.00"),
                new BigDecimal(balance), 10, 5));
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

    private BigDecimal balance(UUID accountId) {
        return client.get()
                .uri(base() + "/api/accounts/" + accountId)
                .header(HttpHeaders.AUTHORIZATION, bearer())
                .retrieve()
                .body(AccountResponse.class)
                .currentBalance();
    }

    private TransferResponse createTransfer(TransferRequest request) {
        return client.post()
                .uri(base() + "/api/transfers")
                .contentType(MediaType.APPLICATION_JSON)
                .header(HttpHeaders.AUTHORIZATION, bearer())
                .body(request)
                .retrieve()
                .body(TransferResponse.class);
    }

    private TransferResponse getTransfer(UUID id) {
        return client.get()
                .uri(base() + "/api/transfers/" + id)
                .header(HttpHeaders.AUTHORIZATION, bearer())
                .retrieve()
                .body(TransferResponse.class);
    }

    private TransferResponse updateTransfer(UUID id, TransferRequest request) {
        return client.put()
                .uri(base() + "/api/transfers/" + id)
                .contentType(MediaType.APPLICATION_JSON)
                .header(HttpHeaders.AUTHORIZATION, bearer())
                .body(request)
                .retrieve()
                .body(TransferResponse.class);
    }

    private void createTransaction(TransactionRequest request) {
        client.post()
                .uri(base() + "/api/transactions")
                .contentType(MediaType.APPLICATION_JSON)
                .header(HttpHeaders.AUTHORIZATION, bearer())
                .body(request)
                .retrieve()
                .toBodilessEntity();
    }

    private PageResponse listPage(int page, int size) {
        return client.get()
                .uri(base() + "/api/transactions?page=" + page + "&size=" + size)
                .header(HttpHeaders.AUTHORIZATION, bearer())
                .retrieve()
                .body(new ParameterizedTypeReference<PageResponse>() {
                });
    }

    private void assertBalances(AccountResponse a, String aBalance, AccountResponse b, String bBalance,
            AccountResponse c, String cBalance) {
        assertThat(balance(a.id())).as(a.name()).isEqualByComparingTo(aBalance);
        assertThat(balance(b.id())).as(b.name()).isEqualByComparingTo(bBalance);
        assertThat(balance(c.id())).as(c.name()).isEqualByComparingTo(cBalance);
    }

    private void deleteTransfer(UUID id) {
        client.delete()
                .uri(base() + "/api/transfers/" + id)
                .header(HttpHeaders.AUTHORIZATION, bearer())
                .retrieve()
                .toBodilessEntity();
    }
}
