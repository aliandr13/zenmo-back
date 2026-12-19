package com.github.aliandr13.zenmo.bill;

import java.sql.Date;
import java.sql.ResultSet;
import java.sql.Timestamp;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

/**
 * JDBC implementation of BillRepository.
 */
@Repository
@RequiredArgsConstructor
public class BillJdbcRepository implements BillRepository {

    private static final String GET_BY_USER = "SELECT * FROM bills WHERE user_id = ? ORDER BY LOWER(name), id";
    private static final String GET_BY_ID_AND_USER = "SELECT * FROM bills WHERE id = ? AND user_id = ?";
    private static final String GET_BY_ID_AND_USER_FOR_UPDATE = GET_BY_ID_AND_USER + " FOR NO KEY UPDATE";
    private static final String GET_BY_ID_AND_USER_FOR_SHARE = GET_BY_ID_AND_USER + " FOR SHARE";
    private static final String LOCK_PAYMENTS =
            "SELECT id FROM transactions WHERE bill_id = ? AND user_id = ? ORDER BY id FOR UPDATE";
    private static final String EXISTS_PAYMENT_WITH_OTHER_CURRENCY =
            """
            SELECT EXISTS (SELECT 1 FROM transactions
                           WHERE bill_id = ? AND user_id = ? AND UPPER(currency) <> UPPER(?))
            """;
    // One row per recent payment (or one row with NULL date for a bill with only older ones), each with the bill's
    // newest payment date. A transaction's bill is always one of its user's (checked when linked).
    private static final String GET_PAYMENTS =
            """
            SELECT l.bill_id, l.last_paid_date, t.transaction_date, t.amount
            FROM (SELECT bill_id, MAX(transaction_date) AS last_paid_date
                  FROM transactions
                  WHERE user_id = ? AND bill_id IS NOT NULL%s
                  GROUP BY bill_id) l
            LEFT JOIN transactions t ON t.bill_id = l.bill_id AND t.user_id = ? AND t.transaction_date >= ?
            ORDER BY l.bill_id, t.transaction_date, t.created_at, t.id
            """;
    private static final String GET_PAYMENTS_BY_USER = GET_PAYMENTS.formatted("");
    private static final String GET_PAYMENTS_BY_ID_AND_USER = GET_PAYMENTS.formatted(" AND bill_id = ?");
    private static final String EXISTS_BY_ACCOUNT_WITH_OTHER_CURRENCY =
            """
            SELECT EXISTS (SELECT 1 FROM bills WHERE user_id = ? AND account_id = ? AND UPPER(currency) <> UPPER(?))
            """;
    private static final String INSERT =
            """
            INSERT INTO bills (id, user_id, name, due_day, expected_amount, currency, account_id, created_at,
                               tracked_since)
            VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)
            """;
    private static final String UPDATE =
            """
            UPDATE bills SET name = ?, due_day = ?, expected_amount = ?, currency = ?, account_id = ?, tracked_since = ?
            WHERE id = ? AND user_id = ?
            """;
    private static final String DELETE_BY_ID = "DELETE FROM bills WHERE id = ? AND user_id = ?";

    private static final RowMapper<Bill> ROW_MAPPER = (rs, rowNum) -> Bill.builder()
            .id(rs.getObject("id", UUID.class))
            .userId(rs.getObject("user_id", UUID.class))
            .name(rs.getString("name"))
            .dueDay(rs.getInt("due_day"))
            .expectedAmount(rs.getBigDecimal("expected_amount"))
            .currency(rs.getString("currency"))
            .accountId(rs.getObject("account_id", UUID.class))
            .createdAt(rs.getTimestamp("created_at").toInstant())
            .trackedSince(rs.getTimestamp("tracked_since").toInstant())
            .build();

    private final JdbcTemplate jdbc;

    @Override
    public List<Bill> findByUserIdOrderByName(UUID userId) {
        return jdbc.query(GET_BY_USER, ROW_MAPPER, userId);
    }

    @Override
    public Optional<Bill> findByIdAndUserId(UUID id, UUID userId) {
        return jdbc.query(GET_BY_ID_AND_USER, ROW_MAPPER, id, userId).stream().findFirst();
    }

    @Override
    public Optional<Bill> findByIdAndUserIdForUpdate(UUID id, UUID userId) {
        return jdbc.query(GET_BY_ID_AND_USER_FOR_UPDATE, ROW_MAPPER, id, userId).stream().findFirst();
    }

    @Override
    public Optional<Bill> findByIdAndUserIdForShare(UUID id, UUID userId) {
        return jdbc.query(GET_BY_ID_AND_USER_FOR_SHARE, ROW_MAPPER, id, userId).stream().findFirst();
    }

    @Override
    public void lockPaymentsByIdAndUserId(UUID id, UUID userId) {
        jdbc.queryForList(LOCK_PAYMENTS, UUID.class, id, userId);
    }

    @Override
    public boolean existsPaymentWithOtherCurrency(UUID id, UUID userId, String currency) {
        return Boolean.TRUE.equals(
                jdbc.queryForObject(EXISTS_PAYMENT_WITH_OTHER_CURRENCY, Boolean.class, id, userId, currency));
    }

    @Override
    public Map<UUID, BillPayments> findPaymentsByUserId(UUID userId, LocalDate from) {
        return payments(GET_PAYMENTS_BY_USER, userId, userId, Date.valueOf(from));
    }

    @Override
    public BillPayments findPaymentsByIdAndUserId(UUID id, UUID userId, LocalDate from) {
        return payments(GET_PAYMENTS_BY_ID_AND_USER, userId, id, userId, Date.valueOf(from))
                .getOrDefault(id, BillPayments.NONE);
    }

    private Map<UUID, BillPayments> payments(String sql, Object... params) {
        Map<UUID, LocalDate> lastPaid = new LinkedHashMap<>();
        Map<UUID, List<BillPayment>> recent = new LinkedHashMap<>();
        jdbc.query(sql, (ResultSet rs) -> {
            UUID billId = rs.getObject("bill_id", UUID.class);
            lastPaid.put(billId, rs.getDate("last_paid_date").toLocalDate());
            List<BillPayment> list = recent.computeIfAbsent(billId, k -> new ArrayList<>());
            Date date = rs.getDate("transaction_date");
            if (date != null) {
                list.add(new BillPayment(date.toLocalDate(), rs.getBigDecimal("amount").negate()));
            }
        }, params);
        Map<UUID, BillPayments> result = new LinkedHashMap<>();
        lastPaid.forEach((billId, date) -> result.put(billId, new BillPayments(date, List.copyOf(recent.get(billId)))));
        return result;
    }

    @Override
    public boolean existsByAccountIdWithOtherCurrency(UUID userId, UUID accountId, String currency) {
        return Boolean.TRUE.equals(
                jdbc.queryForObject(EXISTS_BY_ACCOUNT_WITH_OTHER_CURRENCY, Boolean.class, userId, accountId, currency));
    }

    @Override
    public void save(Bill bill) {
        jdbc.update(INSERT,
                bill.getId(),
                bill.getUserId(),
                bill.getName(),
                bill.getDueDay(),
                bill.getExpectedAmount(),
                bill.getCurrency(),
                bill.getAccountId(),
                Timestamp.from(bill.getCreatedAt()),
                Timestamp.from(bill.getTrackedSince()));
    }

    @Override
    public int update(Bill bill) {
        return jdbc.update(UPDATE,
                bill.getName(),
                bill.getDueDay(),
                bill.getExpectedAmount(),
                bill.getCurrency(),
                bill.getAccountId(),
                Timestamp.from(bill.getTrackedSince()),
                bill.getId(),
                bill.getUserId());
    }

    @Override
    public int deleteByIdAndUserId(UUID id, UUID userId) {
        return jdbc.update(DELETE_BY_ID, id, userId);
    }
}
