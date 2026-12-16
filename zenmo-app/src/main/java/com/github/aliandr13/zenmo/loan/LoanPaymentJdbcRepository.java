package com.github.aliandr13.zenmo.loan;

import com.github.aliandr13.zenmo.transaction.TransactionStatus;
import java.math.BigDecimal;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.LocalDate;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

/**
 * JDBC implementation of LoanPaymentRepository.
 */
@Repository
@RequiredArgsConstructor
public class LoanPaymentJdbcRepository implements LoanPaymentRepository {

    // The parts of a payment are told apart by sign and transfer_id: outgoing transfer leg (amount < 0, transfer),
    // interest (amount < 0, no transfer). The subqueries use transactions_loan_payment_id_idx.
    private static final String GET_BY_USER_AND_ACCOUNT =
            """
            SELECT lp.*,
                   (SELECT t.account_id FROM transactions t
                    WHERE t.loan_payment_id = lp.id AND t.transfer_id IS NOT NULL AND t.amount < 0) AS from_account_id,
                   (SELECT t.transfer_id FROM transactions t
                    WHERE t.loan_payment_id = lp.id AND t.transfer_id IS NOT NULL LIMIT 1) AS transfer_id,
                   (SELECT t.category_id FROM transactions t
                    WHERE t.loan_payment_id = lp.id AND t.transfer_id IS NULL AND t.amount < 0) AS interest_category_id
            FROM loan_payments lp
            WHERE lp.user_id = ? AND lp.account_id = ?
            ORDER BY lp.payment_date, lp.created_at, lp.id
            """;
    private static final String GET_BY_ID_AND_USER_FOR_UPDATE =
            "SELECT * FROM loan_payments WHERE id = ? AND user_id = ? FOR UPDATE";
    private static final String SUM_PRINCIPAL =
            """
            SELECT COALESCE(SUM(total - interest), 0) FROM loan_payments
            WHERE user_id = ? AND account_id = ? AND id IS DISTINCT FROM ?
            """;
    private static final String FIRST_PAYMENT_DATE =
            "SELECT MIN(payment_date) FROM loan_payments WHERE user_id = ? AND account_id = ?";
    private static final String POSTED_TOTALS =
            """
            SELECT account_id, SUM(total - interest) AS principal, SUM(interest) AS interest
            FROM loan_payments
            WHERE user_id = ? AND account_id = ? AND status = ?
            GROUP BY account_id
            """;
    private static final String POSTED_TOTALS_BY_ACCOUNT =
            """
            SELECT account_id, SUM(total - interest) AS principal, SUM(interest) AS interest
            FROM loan_payments
            WHERE user_id = ? AND status = ?
            GROUP BY account_id
            """;
    private static final String INSERT =
            """
            INSERT INTO loan_payments (id, user_id, account_id, payment_date, post_date, status, total, interest,
                                       created_at)
            VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)
            """;
    private static final String UPDATE =
            """
            UPDATE loan_payments SET payment_date = ?, post_date = ?, status = ?, total = ?, interest = ?
            WHERE id = ? AND user_id = ?
            """;
    private static final String DELETE = "DELETE FROM loan_payments WHERE id = ? AND user_id = ?";

    private final JdbcTemplate jdbcTemplate;

    @Override
    public List<LoanPayment> findByUserIdAndAccountId(UUID userId, UUID accountId) {
        return jdbcTemplate.query(GET_BY_USER_AND_ACCOUNT, (rs, rowNum) -> map(rs)
                .fromAccountId(rs.getObject("from_account_id", UUID.class))
                .transferId(rs.getObject("transfer_id", UUID.class))
                .interestCategoryId(rs.getObject("interest_category_id", UUID.class))
                .build(), userId, accountId);
    }

    @Override
    public Optional<LoanPayment> findByIdAndUserIdForUpdate(UUID id, UUID userId) {
        List<LoanPayment> list = jdbcTemplate.query(GET_BY_ID_AND_USER_FOR_UPDATE, ROW_MAPPER, id, userId);
        return list.isEmpty() ? Optional.empty() : Optional.of(list.getFirst());
    }

    @Override
    public BigDecimal sumPrincipal(UUID userId, UUID accountId, UUID excludedId) {
        return jdbcTemplate.queryForObject(SUM_PRINCIPAL, BigDecimal.class, userId, accountId, excludedId);
    }

    @Override
    public Optional<LocalDate> findFirstPaymentDate(UUID userId, UUID accountId) {
        return Optional.ofNullable(jdbcTemplate.queryForObject(FIRST_PAYMENT_DATE, LocalDate.class, userId, accountId));
    }

    @Override
    public LoanTotals postedTotals(UUID userId, UUID accountId) {
        List<LoanTotals> list = jdbcTemplate.query(POSTED_TOTALS, (rs, rowNum) -> totals(rs),
                userId, accountId, TransactionStatus.POSTED.name());
        return list.isEmpty() ? LoanTotals.NONE : list.getFirst();
    }

    @Override
    public Map<UUID, LoanTotals> postedTotalsByAccount(UUID userId) {
        Map<UUID, LoanTotals> totals = new HashMap<>();
        jdbcTemplate.query(POSTED_TOTALS_BY_ACCOUNT, rs -> {
            totals.put(rs.getObject("account_id", UUID.class), totals(rs));
        }, userId, TransactionStatus.POSTED.name());
        return totals;
    }

    @Override
    public void save(LoanPayment p) {
        jdbcTemplate.update(INSERT, p.getId(), p.getUserId(), p.getAccountId(), p.getPaymentDate(), p.getPostDate(),
                p.getStatus().name(), p.getTotal(), p.getInterest(), Timestamp.from(p.getCreatedAt()));
    }

    @Override
    public int update(LoanPayment p) {
        return jdbcTemplate.update(UPDATE, p.getPaymentDate(), p.getPostDate(), p.getStatus().name(), p.getTotal(),
                p.getInterest(), p.getId(), p.getUserId());
    }

    @Override
    public int deleteByIdAndUserId(UUID id, UUID userId) {
        return jdbcTemplate.update(DELETE, id, userId);
    }

    private static LoanTotals totals(ResultSet rs) throws SQLException {
        return new LoanTotals(rs.getBigDecimal("principal"), rs.getBigDecimal("interest"));
    }

    private static final RowMapper<LoanPayment> ROW_MAPPER = (rs, rowNum) -> map(rs).build();

    private static LoanPayment.LoanPaymentBuilder map(ResultSet rs) throws SQLException {
        return LoanPayment.builder()
                .id(rs.getObject("id", UUID.class))
                .userId(rs.getObject("user_id", UUID.class))
                .accountId(rs.getObject("account_id", UUID.class))
                .paymentDate(rs.getObject("payment_date", LocalDate.class))
                .postDate(rs.getObject("post_date", LocalDate.class))
                .status(TransactionStatus.valueOf(rs.getString("status")))
                .total(rs.getBigDecimal("total"))
                .interest(rs.getBigDecimal("interest"))
                .createdAt(rs.getTimestamp("created_at").toInstant());
    }
}
