package com.github.aliandr13.zenmo.repository;

import com.github.aliandr13.zenmo.account.Account;
import com.github.aliandr13.zenmo.account.AccountColumn;
import com.github.aliandr13.zenmo.account.AccountType;
import com.github.aliandr13.zenmo.support.PostgresTestcontainer;
import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.boot.testcontainers.context.ImportTestcontainers;
import org.springframework.dao.DuplicateKeyException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.annotation.Transactional;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@SpringBootTest
@ImportTestcontainers(PostgresTestcontainer.class)
@ActiveProfiles("test")
@Transactional
class AccountJdbcRepositoryIT {

    private static final UUID USER_A = UUID.fromString("aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa");
    private static final UUID USER_B = UUID.fromString("bbbbbbbb-bbbb-bbbb-bbbb-bbbbbbbbbbbb");

    @Autowired
    private AccountJdbcRepository repository;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @BeforeEach
    void setUp() {
        insertUser(USER_A);
        insertUser(USER_B);
    }

    private void insertUser(UUID id) {
        jdbcTemplate.update(
                "INSERT INTO app_user (id, email, password_hash, created_at) VALUES (?, ?, ?, ?)",
                id,
                id + "@test.example",
                "hash",
                Timestamp.from(Instant.now()));
    }

    @Test
    void saveAndFindByIdAndUserId_roundTrip() {
        UUID accountId = UUID.randomUUID();
        Instant created = Instant.now().truncatedTo(ChronoUnit.MILLIS);
        Account toSave = Account.builder()
                .id(accountId)
                .userId(USER_A)
                .name("Main Checking")
                .type(AccountType.CHECKING)
                .currency("USD")
                .creditLimit(null)
                .currentBalance(new BigDecimal("100.50"))
                .statementBalance(new BigDecimal("99.00"))
                .paymentDueDay(null)
                .closingDay(null)
                .archived(false)
                .createdAt(created)
                .build();

        repository.save(toSave);

        Optional<Account> found = repository.findByIdAndUserId(accountId, USER_A);
        assertThat(found).isPresent();
        Account a = found.get();
        assertThat(a.getId()).isEqualTo(accountId);
        assertThat(a.getUserId()).isEqualTo(USER_A);
        assertThat(a.getName()).isEqualTo("Main Checking");
        assertThat(a.getType()).isEqualTo(AccountType.CHECKING);
        assertThat(a.getCurrency()).isEqualTo("USD");
        assertThat(a.getCreditLimit()).isNull();
        assertThat(a.getCurrentBalance()).isEqualByComparingTo("100.50");
        assertThat(a.getStatementBalance()).isEqualByComparingTo("99.00");
        assertThat(a.getPaymentDueDay()).isNull();
        assertThat(a.getClosingDay()).isNull();
        assertThat(a.isArchived()).isFalse();
        assertThat(a.getCreatedAt()).isEqualTo(created);
    }

    @Test
    void save_withCreditFields() {
        UUID accountId = UUID.randomUUID();
        Account toSave = Account.builder()
                .id(accountId)
                .userId(USER_A)
                .name("Visa")
                .type(AccountType.CREDIT)
                .currency("EUR")
                .creditLimit(new BigDecimal("5000.00"))
                .currentBalance(BigDecimal.ZERO)
                .statementBalance(new BigDecimal("-250.25"))
                .paymentDueDay(10)
                .closingDay(5)
                .archived(true)
                .createdAt(Instant.now())
                .build();

        repository.save(toSave);

        Account a = repository.findByIdAndUserId(accountId, USER_A).orElseThrow();
        assertThat(a.getCreditLimit()).isEqualByComparingTo("5000.00");
        assertThat(a.getCurrentBalance()).isEqualByComparingTo("0");
        assertThat(a.getStatementBalance()).isEqualByComparingTo("-250.25");
        assertThat(a.getPaymentDueDay()).isEqualTo(10);
        assertThat(a.getClosingDay()).isEqualTo(5);
        assertThat(a.isArchived()).isTrue();
        assertThat(a.getType()).isEqualTo(AccountType.CREDIT);
    }

    @Test
    void findByIdAndUserId_returnsEmptyWhenWrongUser() {
        UUID accountId = UUID.randomUUID();
        repository.save(sampleAccount(accountId, USER_A));

        assertThat(repository.findByIdAndUserId(accountId, USER_B)).isEmpty();
    }

    @Test
    void findByUserIdOrderByCreatedDesc_ordersNewestFirst_andFiltersByUser() {
        Instant older = Instant.parse("2024-01-01T12:00:00Z");
        Instant newer = Instant.parse("2024-06-01T12:00:00Z");
        UUID idOld = UUID.randomUUID();
        UUID idNew = UUID.randomUUID();

        repository.save(sampleAccountBuilder(idOld, USER_A).name("Old").createdAt(older).build());
        repository.save(sampleAccountBuilder(idNew, USER_A).name("New").createdAt(newer).build());

        UUID otherUserAccount = UUID.randomUUID();
        repository.save(sampleAccountBuilder(otherUserAccount, USER_B).name("B only").createdAt(newer).build());

        List<Account> forA = repository.findByUserIdOrderByCreatedDesc(USER_A);
        assertThat(forA).extracting(Account::getName).containsExactly("New", "Old");

        List<Account> forB = repository.findByUserIdOrderByCreatedDesc(USER_B);
        assertThat(forB).hasSize(1);
        assertThat(forB.getFirst().getName()).isEqualTo("B only");
    }

    @Test
    void updateColumns_returnsZeroForMissingOrAnotherUsersAccount() {
        UUID accountId = UUID.randomUUID();
        repository.save(sampleAccountBuilder(accountId, USER_A).name("Mine").build());

        assertThat(repository.updateColumns(accountId, USER_B, Map.of(AccountColumn.NAME, "Hijacked"))).isZero();
        assertThat(repository.updateColumns(UUID.randomUUID(), USER_A, Map.of(AccountColumn.NAME, "Ghost"))).isZero();
        assertThat(repository.findByIdAndUserId(accountId, USER_A).orElseThrow().getName()).isEqualTo("Mine");
    }

    @Test
    void updateColumns_rejectsEmptyChanges() {
        assertThatThrownBy(() -> repository.updateColumns(UUID.randomUUID(), USER_A, Map.of()))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void findByIdAndUserIdForUpdate_findsOnlyOwnAccount() {
        UUID accountId = UUID.randomUUID();
        repository.save(sampleAccountBuilder(accountId, USER_A).name("Mine").build());

        assertThat(repository.findByIdAndUserIdForUpdate(accountId, USER_A)).get()
                .extracting(Account::getName).isEqualTo("Mine");
        assertThat(repository.findByIdAndUserIdForUpdate(accountId, USER_B)).isEmpty();
    }

    @Test
    void updateColumns_changesOnlyTheGivenColumns() {
        UUID accountId = UUID.randomUUID();
        Account saved = sampleAccountBuilder(accountId, USER_A)
                .name("Before")
                .type(AccountType.CHECKING)
                .currency("USD")
                .currentBalance(new BigDecimal("25.00"))
                .statementBalance(new BigDecimal("30.00"))
                .build();
        repository.save(saved);

        assertThat(repository.updateColumns(accountId, USER_A,
                Map.of(AccountColumn.NAME, "After", AccountColumn.TYPE, AccountType.SAVINGS))).isEqualTo(1);

        Account a = repository.findByIdAndUserId(accountId, USER_A).orElseThrow();
        assertThat(a.getName()).isEqualTo("After");
        assertThat(a.getType()).isEqualTo(AccountType.SAVINGS);
        assertThat(a.getCurrency()).isEqualTo("USD");
        assertThat(a.getCurrentBalance()).isEqualByComparingTo("25.00");
        assertThat(a.getStatementBalance()).isEqualByComparingTo("30.00");
        assertThat(a.getCreatedAt().truncatedTo(ChronoUnit.MILLIS))
                .isEqualTo(saved.getCreatedAt().truncatedTo(ChronoUnit.MILLIS));
    }

    @Test
    void updateColumns_setsAllColumnsIncludingNull() {
        UUID accountId = UUID.randomUUID();
        repository.save(sampleAccountBuilder(accountId, USER_A)
                .type(AccountType.CREDIT)
                .creditLimit(new BigDecimal("1000.00"))
                .paymentDueDay(10)
                .closingDay(5)
                .build());
        Map<AccountColumn, Object> changes = new EnumMap<>(AccountColumn.class);
        changes.put(AccountColumn.NAME, "Renamed");
        changes.put(AccountColumn.TYPE, AccountType.CHECKING);
        changes.put(AccountColumn.CURRENCY, "EUR");
        changes.put(AccountColumn.CREDIT_LIMIT, null);
        changes.put(AccountColumn.CURRENT_BALANCE, new BigDecimal("12.34"));
        changes.put(AccountColumn.STATEMENT_BALANCE, new BigDecimal("56.78"));
        changes.put(AccountColumn.PAYMENT_DUE_DAY, null);
        changes.put(AccountColumn.CLOSING_DAY, null);

        assertThat(repository.updateColumns(accountId, USER_A, changes)).isEqualTo(1);

        Account a = repository.findByIdAndUserId(accountId, USER_A).orElseThrow();
        assertThat(a.getName()).isEqualTo("Renamed");
        assertThat(a.getType()).isEqualTo(AccountType.CHECKING);
        assertThat(a.getCurrency()).isEqualTo("EUR");
        assertThat(a.getCreditLimit()).isNull();
        assertThat(a.getCurrentBalance()).isEqualByComparingTo("12.34");
        assertThat(a.getStatementBalance()).isEqualByComparingTo("56.78");
        assertThat(a.getPaymentDueDay()).isNull();
        assertThat(a.getClosingDay()).isNull();
    }

    @Test
    void adjustBalance_addsPositiveAndNegativeDeltas() {
        UUID accountId = UUID.randomUUID();
        repository.save(sampleAccountBuilder(accountId, USER_A)
                .currentBalance(new BigDecimal("1000.00"))
                .statementBalance(new BigDecimal("10.00"))
                .build());

        assertThat(repository.adjustBalance(accountId, USER_A, new BigDecimal("-50.25"))).isEqualTo(1);
        assertThat(repository.adjustBalance(accountId, USER_A, new BigDecimal("20.00"))).isEqualTo(1);

        Account a = repository.findByIdAndUserId(accountId, USER_A).orElseThrow();
        assertThat(a.getCurrentBalance()).isEqualByComparingTo("969.75");
        assertThat(a.getStatementBalance()).isEqualByComparingTo("10.00");
    }

    @Test
    void adjustBalance_canGoNegative() {
        UUID accountId = UUID.randomUUID();
        repository.save(sampleAccountBuilder(accountId, USER_A).currentBalance(new BigDecimal("-200.00")).build());

        repository.adjustBalance(accountId, USER_A, new BigDecimal("-50.00"));

        assertThat(repository.findByIdAndUserId(accountId, USER_A).orElseThrow().getCurrentBalance())
                .isEqualByComparingTo("-250.00");
    }

    @Test
    void adjustBalance_doesNothingForOtherUsersAccount() {
        UUID accountId = UUID.randomUUID();
        repository.save(sampleAccountBuilder(accountId, USER_A).currentBalance(new BigDecimal("100.00")).build());

        assertThat(repository.adjustBalance(accountId, USER_B, new BigDecimal("-50.00"))).isZero();

        assertThat(repository.findByIdAndUserId(accountId, USER_A).orElseThrow().getCurrentBalance())
                .isEqualByComparingTo("100.00");
    }

    @Test
    void deleteByIdAndUserId_removesRow() {
        UUID accountId = UUID.randomUUID();
        repository.save(sampleAccount(accountId, USER_A));

        assertThat(repository.deleteByIdAndUserId(accountId, USER_A)).isEqualTo(1);

        assertThat(repository.findByIdAndUserId(accountId, USER_A)).isEmpty();
    }

    @Test
    void deleteByIdAndUserId_doesNothingForAnotherUsersAccount() {
        UUID accountId = UUID.randomUUID();
        repository.save(sampleAccount(accountId, USER_A));

        assertThat(repository.deleteByIdAndUserId(accountId, USER_B)).isZero();

        assertThat(repository.findByIdAndUserId(accountId, USER_A)).isPresent();
    }

    @Test
    void save_rejectsSameNameIgnoringCaseForSameUserAndType() {
        repository.save(sampleAccountBuilder(UUID.randomUUID(), USER_A).name("Visa").build());

        assertThatThrownBy(() -> repository.save(sampleAccountBuilder(UUID.randomUUID(), USER_A).name("VISA").build()))
                .isInstanceOf(DuplicateKeyException.class);
    }

    @Test
    void save_allowsSameNameForOtherTypeOrOtherUser() {
        repository.save(sampleAccountBuilder(UUID.randomUUID(), USER_A).name("Visa").build());
        repository.save(sampleAccountBuilder(UUID.randomUUID(), USER_A).name("visa").type(AccountType.SAVINGS).build());
        repository.save(sampleAccountBuilder(UUID.randomUUID(), USER_B).name("VISA").build());

        assertThat(repository.findByUserIdOrderByCreatedDesc(USER_A)).hasSize(2);
        assertThat(repository.findByUserIdOrderByCreatedDesc(USER_B)).hasSize(1);
    }

    private Account sampleAccount(UUID id, UUID userId) {
        return sampleAccountBuilder(id, userId).build();
    }

    private Account.AccountBuilder sampleAccountBuilder(UUID id, UUID userId) {
        return Account.builder()
                .id(id)
                .userId(userId)
                .name("Acc")
                .type(AccountType.CASH)
                .currency("USD")
                .creditLimit(null)
                .currentBalance(BigDecimal.ZERO)
                .statementBalance(BigDecimal.ZERO)
                .paymentDueDay(null)
                .closingDay(null)
                .archived(false)
                .createdAt(Instant.now());
    }
}
