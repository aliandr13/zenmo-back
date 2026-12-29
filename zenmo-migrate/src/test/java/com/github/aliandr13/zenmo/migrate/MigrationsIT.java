package com.github.aliandr13.zenmo.migrate;

import java.math.BigDecimal;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.LocalDate;
import java.util.UUID;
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
 * migrations, but only through the API; this is the only test of {@link MigrateMain}. Skipped when Docker isn't
 * available.
 */
@Testcontainers(disabledWithoutDocker = true)
class MigrationsIT {

    /** Owner of every row the tests insert; created in {@link #migrate()} (the migrations seed no users). */
    private static final UUID TEST_USER = UUID.randomUUID();

    @Container
    private static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:19");

    private static UUID checking;
    private static UUID card;

    @BeforeAll
    static void migrate() throws SQLException {
        System.setProperty("zenmo.datasource.url", POSTGRES.getJdbcUrl());
        System.setProperty("zenmo.datasource.username", POSTGRES.getUsername());
        System.setProperty("zenmo.datasource.password", POSTGRES.getPassword());
        MigrateMain.main(new String[0]);

        insertUser();
        checking = insertAccount("Checking", "CHECKING");
        card = insertAccount("Visa", "CREDIT");
    }

    @Test
    void allMigrationsApplied() throws SQLException {
        try (Connection c = connect(); Statement st = c.createStatement();
                ResultSet rs = st.executeQuery(
                        "SELECT count(*), bool_and(success) FROM flyway_schema_history WHERE version IS NOT NULL")) {
            rs.next();
            assertThat(rs.getInt(1)).isEqualTo(10);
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
    void statementMigrationDropsAccountStatementBalance() throws SQLException {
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

    @Test
    void loanFieldsAreRequiredForLoansOnly() throws SQLException {
        insertLoan("Car", "1000.00", LocalDate.of(2024, 3, 16), null);
        insertLoan("Home", "1000.00", LocalDate.of(2024, 3, 16), 16);

        assertSqlState("23514", () -> insertLoan("No amount", null, LocalDate.of(2024, 3, 16), null));
        assertSqlState("23514", () -> insertLoan("Zero", "0.00", LocalDate.of(2024, 3, 16), null));
        assertSqlState("23514", () -> insertLoan("No start", "1000.00", null, null));
        assertSqlState("23514", () -> insertLoan("Bad day", "1000.00", LocalDate.of(2024, 3, 16), 32));
        try (Connection c = connect(); PreparedStatement ps = c.prepareStatement(
                "UPDATE account SET loan_amount = 1 WHERE id = ?")) {
            ps.setObject(1, checking);
            assertSqlState("23514", ps::executeUpdate);
        }
    }

    @Test
    void loanPaymentInterestIsWithinTheTotal() throws SQLException {
        UUID loan = insertLoan("Van", "1000.00", LocalDate.of(2024, 3, 16), null);
        UUID payment = insertLoanPayment(loan, "100.00", "100.00");

        assertSqlState("23514", () -> insertLoanPayment(loan, "100.00", "100.01"));
        assertSqlState("23514", () -> insertLoanPayment(loan, "100.00", "-0.01"));
        assertSqlState("23514", () -> insertLoanPayment(loan, "0.00", "0.00"));
        // Deleting the payment detaches its transactions instead of deleting them.
        try (Connection c = connect(); Statement st = c.createStatement()) {
            st.executeUpdate("INSERT INTO transactions (user_id, account_id, transaction_date, amount, currency, "
                    + "status, loan_payment_id) VALUES ('" + TEST_USER + "', '" + checking
                    + "', CURRENT_DATE, -7.77, 'USD', 'PENDING', '" + payment + "')");
            st.executeUpdate("DELETE FROM loan_payments WHERE id = '" + payment + "'");
            try (ResultSet rs = st.executeQuery(
                    "SELECT count(*) FROM transactions WHERE account_id = '" + checking + "' AND amount = -7.77")) {
                rs.next();
                assertThat(rs.getInt(1)).isEqualTo(1);
            }
        }
    }

    @Test
    void billNameIsUniqueIgnoringCaseAndDeletingTheAccountKeepsTheBill() throws SQLException {
        UUID wallet = insertAccount("Wallet", "CASH");
        insertBill("Water", 15, "20.00", wallet);

        assertSqlState("23505", () -> insertBill("WATER", 1, "1.00", null));
        assertSqlState("23514", () -> insertBill("Day 0", 0, "1.00", null));
        assertSqlState("23514", () -> insertBill("Day 32", 32, "1.00", null));
        assertSqlState("23514", () -> insertBill("Zero", 31, "0.00", null));
        try (Connection c = connect(); Statement st = c.createStatement()) {
            st.executeUpdate("DELETE FROM account WHERE id = '" + wallet + "'");
            try (ResultSet rs = st.executeQuery("SELECT account_id FROM bills WHERE name = 'Water'")) {
                assertThat(rs.next()).isTrue();
                assertThat(rs.getObject(1)).isNull();
            }
        }
    }

    @Test
    void onlyAPlainExpensePaysABillAndDeletingTheBillKeepsTheTransaction() throws SQLException {
        UUID bill = insertBill("Phone", 5, "30.00", null);
        UUID payment = insertBillPayment(bill, checking, "-30.00", null);

        assertSqlState("23514", () -> insertBillPayment(bill, checking, "30.00", null));
        assertSqlState("23514", () -> insertBillPayment(bill, checking, "-30.00", UUID.randomUUID()));
        try (Connection c = connect(); Statement st = c.createStatement()) {
            st.executeUpdate("DELETE FROM bills WHERE id = '" + bill + "'");
            try (ResultSet rs = st.executeQuery("SELECT bill_id FROM transactions WHERE id = '" + payment + "'")) {
                assertThat(rs.next()).isTrue();
                assertThat(rs.getObject(1)).isNull();
            }
        }
    }

    @Test
    void billTrackedSinceDefaultsToNow() throws SQLException {
        // The API always sets it (created_at, or the time of a due day change); the default is for rows inserted in SQL.
        UUID bill = insertBill("Rent", 1, "900.00", null);
        try (Connection c = connect(); Statement st = c.createStatement();
                ResultSet rs = st.executeQuery("SELECT tracked_since > now() - INTERVAL '1 hour' FROM bills WHERE id = '"
                        + bill + "'")) {
            rs.next();
            assertThat(rs.getBoolean(1)).isTrue();
        }
    }

    @Test
    void outboxEmailIsPendingByDefaultAndUniquePerDedupeKey() throws SQLException {
        String insert = "INSERT INTO email_outbox (user_id, type, dedupe_key) VALUES ('" + TEST_USER + "', 'TEST', ";
        execute(insert + "NULL)");
        execute(insert + "NULL)");
        execute(insert + "'once')");

        assertSqlState("23505", () -> execute(insert + "'once')"));
        assertSqlState("23514", () -> execute("UPDATE email_outbox SET status = 'OTHER'"));
        assertSqlState("23514", () -> execute("UPDATE email_outbox SET status = 'SENT'"));
        assertSqlState("23514", () -> execute("UPDATE email_outbox SET params = '[]'"));
        try (Connection c = connect(); Statement st = c.createStatement();
                ResultSet rs = st.executeQuery("SELECT count(*) FROM email_outbox "
                        + "WHERE status = 'PENDING' AND attempts = 0 AND next_attempt_at <= now() AND params = '{}'")) {
            rs.next();
            assertThat(rs.getInt(1)).isEqualTo(3);
        }
    }

    @Test
    void verificationTokenHashIsUnique() throws SQLException {
        String insert = "INSERT INTO email_verification_token (user_id, token_hash, expires_at) VALUES ('"
                + TEST_USER + "', 'hash', now())";
        execute(insert);

        assertSqlState("23505", () -> execute(insert));
    }

    @Test
    void passwordResetTokenHashIsUnique() throws SQLException {
        String insert = "INSERT INTO password_reset_token (user_id, token_hash, expires_at) VALUES ('"
                + TEST_USER + "', 'hash', now())";
        execute(insert);

        assertSqlState("23505", () -> execute(insert));
    }

    private static void execute(String sql) throws SQLException {
        try (Connection c = connect(); Statement st = c.createStatement()) {
            st.executeUpdate(sql);
        }
    }

    /** Inserts a transaction linked to a bill (and to a transfer, when {@code transferId} is given). */
    private static UUID insertBillPayment(UUID billId, UUID accountId, String amount, UUID transferId)
            throws SQLException {
        try (Connection c = connect(); PreparedStatement ps = c.prepareStatement(
                """
                INSERT INTO transactions (user_id, account_id, transaction_date, amount, currency, status, bill_id,
                                          transfer_id)
                VALUES (?, ?, CURRENT_DATE, ?, 'USD', 'PENDING', ?, ?) RETURNING id
                """)) {
            ps.setObject(1, TEST_USER);
            ps.setObject(2, accountId);
            ps.setBigDecimal(3, new BigDecimal(amount));
            ps.setObject(4, billId);
            ps.setObject(5, transferId);
            try (ResultSet rs = ps.executeQuery()) {
                rs.next();
                return rs.getObject(1, UUID.class);
            }
        }
    }

    /** Inserts a bill without an id, so the {@code uuidv7()} default is used. */
    private static UUID insertBill(String name, int dueDay, String amount, UUID accountId) throws SQLException {
        try (Connection c = connect(); PreparedStatement ps = c.prepareStatement(
                """
                INSERT INTO bills (user_id, name, due_day, expected_amount, currency, account_id)
                VALUES (?, ?, ?, ?, 'USD', ?) RETURNING id
                """)) {
            ps.setObject(1, TEST_USER);
            ps.setString(2, name);
            ps.setInt(3, dueDay);
            ps.setBigDecimal(4, new BigDecimal(amount));
            ps.setObject(5, accountId);
            try (ResultSet rs = ps.executeQuery()) {
                rs.next();
                return rs.getObject(1, UUID.class);
            }
        }
    }

    private static UUID insertLoan(String name, String amount, LocalDate start, Integer dueDay)
            throws SQLException {
        UUID id = UUID.randomUUID();
        try (Connection c = connect(); PreparedStatement ps = c.prepareStatement(
                """
                INSERT INTO account (id, user_id, name, type, currency, loan_amount, loan_start_date, payment_due_day)
                VALUES (?, ?, ?, 'LOAN', 'USD', ?, ?, ?)
                """)) {
            ps.setObject(1, id);
            ps.setObject(2, TEST_USER);
            ps.setString(3, name);
            ps.setBigDecimal(4, amount == null ? null : new BigDecimal(amount));
            ps.setObject(5, start);
            ps.setObject(6, dueDay, java.sql.Types.INTEGER);
            ps.executeUpdate();
        }
        return id;
    }

    /** Inserts a loan payment without an id, so the {@code uuidv7()} default is used. */
    private static UUID insertLoanPayment(UUID loan, String total, String interest) throws SQLException {
        try (Connection c = connect(); PreparedStatement ps = c.prepareStatement(
                """
                INSERT INTO loan_payments (user_id, account_id, payment_date, status, total, interest)
                VALUES (?, ?, CURRENT_DATE, 'PENDING', ?, ?) RETURNING id
                """)) {
            ps.setObject(1, TEST_USER);
            ps.setObject(2, loan);
            ps.setBigDecimal(3, new BigDecimal(total));
            ps.setBigDecimal(4, new BigDecimal(interest));
            try (ResultSet rs = ps.executeQuery()) {
                rs.next();
                return rs.getObject(1, UUID.class);
            }
        }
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

    private static void insertUser() throws SQLException {
        try (Connection c = connect(); PreparedStatement ps = c.prepareStatement(
                "INSERT INTO app_user (id, email, password_hash) VALUES (?, 'migrations-it@example.com', 'x')")) {
            ps.setObject(1, TEST_USER);
            ps.executeUpdate();
        }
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
