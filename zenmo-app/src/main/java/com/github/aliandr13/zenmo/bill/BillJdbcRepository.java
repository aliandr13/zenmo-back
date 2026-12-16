package com.github.aliandr13.zenmo.bill;

import java.sql.Timestamp;
import java.util.List;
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
    private static final String EXISTS_BY_ACCOUNT_WITH_OTHER_CURRENCY =
            """
            SELECT EXISTS (SELECT 1 FROM bills WHERE user_id = ? AND account_id = ? AND UPPER(currency) <> UPPER(?))
            """;
    private static final String INSERT =
            """
            INSERT INTO bills (id, user_id, name, due_day, expected_amount, currency, account_id, created_at)
            VALUES (?, ?, ?, ?, ?, ?, ?, ?)
            """;
    private static final String UPDATE =
            """
            UPDATE bills SET name = ?, due_day = ?, expected_amount = ?, currency = ?, account_id = ?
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
                Timestamp.from(bill.getCreatedAt()));
    }

    @Override
    public int update(Bill bill) {
        return jdbc.update(UPDATE,
                bill.getName(),
                bill.getDueDay(),
                bill.getExpectedAmount(),
                bill.getCurrency(),
                bill.getAccountId(),
                bill.getId(),
                bill.getUserId());
    }

    @Override
    public int deleteByIdAndUserId(UUID id, UUID userId) {
        return jdbc.update(DELETE_BY_ID, id, userId);
    }
}
