package com.github.aliandr13.zenmo.migrate;

import java.math.BigDecimal;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.UUID;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Runs all Flyway migrations through {@link MigrateMain} on a real PostgreSQL and checks the schema constraints
 * directly (partial unique indexes, check constraints, {@code uuidv7()}). The app's integration tests run on the same
 * migrations, but only through the API; this is the only test of {@link MigrateMain}. Before the newer migrations
 * run, the database is migrated to V6 and seeded with data that V7 moves ({@code account.statement_balance}).
 * Skipped when Docker isn't available.
 */
@Testcontainers(disabledWithoutDocker = true)
class MigrationsIT {

    /** Seeded by V6. */
    private static final UUID TEST_USER = UUID.fromString("3e1fdcdf-3031-431a-ba1e-04cd08d5a8fa");

    @Container
    private static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:18");

    private static UUID checking;
    private static UUID card;
    /** Seeded at V6: credit cards with and without a statement balance, and a checking account with one. */
    private static UUID v6Card;
    private static UUID v6CardEndOfMonth;
    private static UUID v6CardZero;
    /** Closes on the migration day: that day's period isn't closed yet, so its statement is the previous one. */
    private static UUID v6CardClosingToday;
    private static int closingToday;
    private static UUID v6Checking;
    /** CURRENT_DATE right after V7 ran (the test doesn't run across midnight). */
    private static LocalDate migratedOn;

    @BeforeAll
    static void migrate() throws SQLException {
        Flyway.configure()
                .dataSource(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword())
                .locations("classpath:db/migration")
                .target("6")
                .load()
                .migrate();
        v6Card = insertV6Account("Amex", "CREDIT", "450.00", 22, 28);
        v6CardEndOfMonth = insertV6Account("Chase", "CREDIT", "-12.50", 31, 31);
        v6CardZero = insertV6Account("Citi", "CREDIT", "0", 10, 5);
        closingToday = currentDate().getDayOfMonth();
        v6CardClosingToday = insertV6Account("Discover", "CREDIT", "30.00", 15, closingToday);
        v6Checking = insertV6Account("Bank", "CHECKING", "99.00", null, null);

        System.setProperty("zenmo.datasource.url", POSTGRES.getJdbcUrl());
        System.setProperty("zenmo.datasource.username", POSTGRES.getUsername());
        System.setProperty("zenmo.datasource.password", POSTGRES.getPassword());
        MigrateMain.main(new String[0]);
        migratedOn = currentDate();

        checking = insertAccount("Checking", "CHECKING");
        card = insertAccount("Visa", "CREDIT");
    }

    @Test
    void allMigrationsApplied() throws SQLException {
        try (Connection c = connect(); Statement st = c.createStatement();
                ResultSet rs = st.executeQuery(
                        "SELECT count(*), bool_and(success) FROM flyway_schema_history WHERE version IS NOT NULL")) {
            rs.next();
            assertThat(rs.getInt(1)).isEqualTo(7);
            assertThat(rs.getBoolean(2)).isTrue();
        }
    }

    @Test
    void transferIndexesExist() throws SQLException {
        try (Connection c = connect(); Statement st = c.createStatement();
                ResultSet rs = st.executeQuery("""
                        SELECT indexname FROM pg_indexes
                        WHERE tablename = 'transactions' AND indexname LIKE 'transactions_transfer%'
                        ORDER BY indexname
                        """)) {
            StringBuilder names = new StringBuilder();
            while (rs.next()) {
                names.append(rs.getString(1)).append(' ');
            }
            assertThat(names.toString().trim()).isEqualTo(
                    "transactions_transfer_id_idx transactions_transfer_in_idx transactions_transfer_out_idx");
        }
    }

    @Test
    void transferAllowsOneOutgoingAndOneIncomingLeg() throws SQLException {
        UUID transferId = UUID.randomUUID();
        insertLeg(transferId, checking, "-10.00", null);
        insertLeg(transferId, card, "10.00", null);

        assertSqlState("23505", () -> insertLeg(transferId, checking, "-5.00", null));
        assertSqlState("23505", () -> insertLeg(transferId, card, "5.00", null));
    }

    @Test
    void regularTransactionsAreNotLimitedByTransferIndexes() throws SQLException {
        insertLeg(null, checking, "-1.00", null);
        insertLeg(null, checking, "-1.00", null);
    }

    @Test
    void transferLegCannotHaveCategoryOrZeroAmount() throws SQLException {
        UUID category = UUID.randomUUID();
        try (Connection c = connect(); PreparedStatement ps = c.prepareStatement(
                "INSERT INTO category (id, user_id, name) VALUES (?, ?, 'Food')")) {
            ps.setObject(1, category);
            ps.setObject(2, TEST_USER);
            ps.executeUpdate();
        }

        assertSqlState("23514", () -> insertLeg(UUID.randomUUID(), checking, "-1.00", category));
        assertSqlState("23514", () -> insertLeg(UUID.randomUUID(), checking, "0.00", null));
        insertLeg(null, checking, "-1.00", category);
    }

    @Test
    void v7MovesNonZeroCreditStatementBalancesToStatements() throws SQLException {
        assertMovedStatement(v6Card, "450.00", 28, 22);
        assertMovedStatement(v6CardEndOfMonth, "-12.50", 31, 31);
        assertMovedStatement(v6CardClosingToday, "30.00", closingToday, 15);
        assertThat(closingDate(v6CardClosingToday)).isBefore(migratedOn);
        assertThat(statementCount(v6CardZero)).isZero();
        assertThat(statementCount(v6Checking)).isZero();
    }

    @Test
    void v7DropsAccountStatementBalance() throws SQLException {
        try (Connection c = connect(); Statement st = c.createStatement();
                ResultSet rs = st.executeQuery("""
                        SELECT count(*) FROM information_schema.columns
                        WHERE table_name = 'account' AND column_name = 'statement_balance'
                        """)) {
            rs.next();
            assertThat(rs.getInt(1)).isZero();
        }
    }

    @Test
    void statementIsUniquePerAccountAndClosingDateAndDueIsNotBeforeClosing() throws SQLException {
        LocalDate closing = LocalDate.of(2026, 1, 10);
        insertStatement(card, closing, closing.plusDays(20));
        insertStatement(checking, closing, closing);

        assertSqlState("23505", () -> insertStatement(card, closing, closing.plusDays(5)));
        LocalDate next = closing.plusMonths(1);
        assertSqlState("23514", () -> insertStatement(card, next, next.minusDays(1)));
    }

    /** The day of month, clamped to the month's last day (same rule as V7). */
    private static LocalDate day(YearMonth month, int day) {
        return month.atDay(Math.min(day, month.lengthOfMonth()));
    }

    /** Expects one statement: closed on the latest closing day before the migration day, due right after. */
    private static void assertMovedStatement(UUID accountId, String balance, int closingDay, int dueDay)
            throws SQLException {
        YearMonth month = YearMonth.from(migratedOn);
        LocalDate closing = day(month, closingDay);
        if (!closing.isBefore(migratedOn)) {
            closing = day(month.minusMonths(1), closingDay);
        }
        LocalDate due = day(YearMonth.from(closing), dueDay);
        if (!due.isAfter(closing)) {
            due = day(YearMonth.from(closing).plusMonths(1), dueDay);
        }
        try (Connection c = connect(); PreparedStatement ps = c.prepareStatement(
                "SELECT user_id, closing_date, due_date, balance FROM statement WHERE account_id = ?")) {
            ps.setObject(1, accountId);
            try (ResultSet rs = ps.executeQuery()) {
                assertThat(rs.next()).isTrue();
                assertThat(rs.getObject("user_id", UUID.class)).isEqualTo(TEST_USER);
                assertThat(rs.getObject("closing_date", LocalDate.class)).isEqualTo(closing);
                assertThat(rs.getObject("due_date", LocalDate.class)).isEqualTo(due);
                assertThat(rs.getBigDecimal("balance")).isEqualByComparingTo(balance);
                assertThat(rs.next()).isFalse();
            }
        }
    }

    private static int statementCount(UUID accountId) throws SQLException {
        try (Connection c = connect(); PreparedStatement ps = c.prepareStatement(
                "SELECT count(*) FROM statement WHERE account_id = ?")) {
            ps.setObject(1, accountId);
            try (ResultSet rs = ps.executeQuery()) {
                rs.next();
                return rs.getInt(1);
            }
        }
    }

    private static LocalDate closingDate(UUID accountId) throws SQLException {
        try (Connection c = connect(); PreparedStatement ps = c.prepareStatement(
                "SELECT closing_date FROM statement WHERE account_id = ?")) {
            ps.setObject(1, accountId);
            try (ResultSet rs = ps.executeQuery()) {
                rs.next();
                return rs.getObject(1, LocalDate.class);
            }
        }
    }

    private static LocalDate currentDate() throws SQLException {
        try (Connection c = connect(); Statement st = c.createStatement();
                ResultSet rs = st.executeQuery("SELECT CURRENT_DATE")) {
            rs.next();
            return rs.getObject(1, LocalDate.class);
        }
    }

    /** Inserts an account with the V6 schema, which still has {@code statement_balance}. */
    private static UUID insertV6Account(String name, String type, String statementBalance, Integer dueDay,
                                        Integer closingDay) throws SQLException {
        UUID id = UUID.randomUUID();
        try (Connection c = connect(); PreparedStatement ps = c.prepareStatement(
                """
                INSERT INTO account (id, user_id, name, type, currency, statement_balance, payment_due_day,
                                     closing_day)
                VALUES (?, ?, ?, ?, 'USD', ?, ?, ?)
                """)) {
            ps.setObject(1, id);
            ps.setObject(2, TEST_USER);
            ps.setString(3, name);
            ps.setString(4, type);
            ps.setBigDecimal(5, new BigDecimal(statementBalance));
            ps.setObject(6, dueDay, java.sql.Types.INTEGER);
            ps.setObject(7, closingDay, java.sql.Types.INTEGER);
            ps.executeUpdate();
        }
        return id;
    }

    /** Inserts a statement without an id, so the {@code uuidv7()} default is used. */
    private static void insertStatement(UUID accountId, LocalDate closing, LocalDate due) throws SQLException {
        try (Connection c = connect(); PreparedStatement ps = c.prepareStatement(
                """
                INSERT INTO statement (user_id, account_id, closing_date, due_date, balance)
                VALUES (?, ?, ?, ?, 1.00)
                """)) {
            ps.setObject(1, TEST_USER);
            ps.setObject(2, accountId);
            ps.setObject(3, closing);
            ps.setObject(4, due);
            ps.executeUpdate();
        }
    }

    private interface SqlAction {
        void run() throws SQLException;
    }

    private static void assertSqlState(String sqlState, SqlAction action) {
        assertThatThrownBy(action::run)
                .isInstanceOf(SQLException.class)
                .satisfies(e -> assertThat(((SQLException) e).getSQLState()).isEqualTo(sqlState));
    }

    private static UUID insertAccount(String name, String type) throws SQLException {
        UUID id = UUID.randomUUID();
        boolean credit = "CREDIT".equals(type);
        try (Connection c = connect(); PreparedStatement ps = c.prepareStatement(
                """
                INSERT INTO account (id, user_id, name, type, currency, payment_due_day, closing_day)
                VALUES (?, ?, ?, ?, 'USD', ?, ?)
                """)) {
            ps.setObject(1, id);
            ps.setObject(2, TEST_USER);
            ps.setString(3, name);
            ps.setString(4, type);
            ps.setObject(5, credit ? 10 : null, java.sql.Types.INTEGER);
            ps.setObject(6, credit ? 5 : null, java.sql.Types.INTEGER);
            ps.executeUpdate();
        }
        return id;
    }

    /** Inserts a transaction without an id, so the {@code uuidv7()} default is used. */
    private static void insertLeg(UUID transferId, UUID accountId, String amount, UUID categoryId)
            throws SQLException {
        try (Connection c = connect(); PreparedStatement ps = c.prepareStatement(
                """
                INSERT INTO transactions (user_id, account_id, category_id, transaction_date, amount, currency, status,
                                          transfer_id)
                VALUES (?, ?, ?, CURRENT_DATE, ?, 'USD', 'PENDING', ?)
                """)) {
            ps.setObject(1, TEST_USER);
            ps.setObject(2, accountId);
            ps.setObject(3, categoryId);
            ps.setBigDecimal(4, new BigDecimal(amount));
            ps.setObject(5, transferId);
            ps.executeUpdate();
        }
    }

    private static Connection connect() throws SQLException {
        return DriverManager.getConnection(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword());
    }
}
