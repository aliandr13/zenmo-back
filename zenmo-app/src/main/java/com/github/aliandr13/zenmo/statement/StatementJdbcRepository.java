package com.github.aliandr13.zenmo.statement;

import com.github.aliandr13.zenmo.transaction.TransactionStatus;
import java.math.BigDecimal;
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
 * JDBC implementation of StatementRepository.
 */
@Repository
@RequiredArgsConstructor
public class StatementJdbcRepository implements StatementRepository {

    // Each statement with the credits paid against it: POSTED positive amounts on the card (payments and refunds)
    // posted after its closing date and, when a newer statement exists, on or before the newer one's closing date.
    // A transaction without a post date counts on its transaction date. The window runs over all statements of the
    // user (or account) before the outer WHERE picks rows, so next_closing_date is always the real next statement.
    // The first parameter is the transaction status; %s is the filter inside the window query, %s the outer one.
    private static final String SELECT_PAID =
            """
            SELECT s.*, COALESCE(p.paid, 0) AS paid
            FROM (SELECT s.*,
                         LEAD(s.closing_date) OVER (PARTITION BY s.account_id ORDER BY s.closing_date)
                             AS next_closing_date
                  FROM statement s
                  WHERE %s) s
            LEFT JOIN LATERAL (
                SELECT SUM(t.amount) AS paid
                FROM transactions t
                WHERE t.user_id = s.user_id AND t.account_id = s.account_id AND t.status = ? AND t.amount > 0
                  AND COALESCE(t.post_date, t.transaction_date) > s.closing_date
                  AND (s.next_closing_date IS NULL
                       OR COALESCE(t.post_date, t.transaction_date) <= s.next_closing_date)
            ) p ON TRUE
            WHERE %s
            ORDER BY s.closing_date DESC
            """;
    private static final String BY_USER_AND_ACCOUNT = "s.user_id = ? AND s.account_id = ?";
    private static final String GET_BY_USER_AND_ACCOUNT = SELECT_PAID.formatted(BY_USER_AND_ACCOUNT, "TRUE");
    private static final String GET_BY_ID = SELECT_PAID.formatted(BY_USER_AND_ACCOUNT, "s.id = ?");
    private static final String GET_LATEST_BY_ACCOUNT =
            SELECT_PAID.formatted(BY_USER_AND_ACCOUNT, "s.next_closing_date IS NULL");
    private static final String GET_LATEST_BY_USER =
            SELECT_PAID.formatted("s.user_id = ?", "s.next_closing_date IS NULL");
    private static final String INSERT =
            """
            INSERT INTO statement (id, user_id, account_id, closing_date, due_date, balance, created_at)
            VALUES (?, ?, ?, ?, ?, ?, ?)
            """;
    private static final String UPDATE =
            """
            UPDATE statement SET closing_date = ?, due_date = ?, balance = ?
            WHERE id = ? AND user_id = ? AND account_id = ?
            """;
    private static final String DELETE = "DELETE FROM statement WHERE id = ? AND user_id = ? AND account_id = ?";

    private static final String POSTED = TransactionStatus.POSTED.name();

    private final JdbcTemplate jdbcTemplate;

    @Override
    public List<PaidStatement> findByUserIdAndAccountId(UUID userId, UUID accountId) {
        return jdbcTemplate.query(GET_BY_USER_AND_ACCOUNT, ROW_MAPPER, userId, accountId, POSTED);
    }

    @Override
    public Optional<PaidStatement> findByIdAndUserIdAndAccountId(UUID id, UUID userId, UUID accountId) {
        return first(jdbcTemplate.query(GET_BY_ID, ROW_MAPPER, userId, accountId, POSTED, id));
    }

    @Override
    public Optional<PaidStatement> findLatestByUserIdAndAccountId(UUID userId, UUID accountId) {
        return first(jdbcTemplate.query(GET_LATEST_BY_ACCOUNT, ROW_MAPPER, userId, accountId, POSTED));
    }

    @Override
    public Map<UUID, PaidStatement> findLatestByUserId(UUID userId) {
        Map<UUID, PaidStatement> latest = new HashMap<>();
        for (PaidStatement ps : jdbcTemplate.query(GET_LATEST_BY_USER, ROW_MAPPER, userId, POSTED)) {
            latest.put(ps.statement().getAccountId(), ps);
        }
        return latest;
    }

    @Override
    public void save(Statement statement) {
        jdbcTemplate.update(INSERT,
                statement.getId(),
                statement.getUserId(),
                statement.getAccountId(),
                statement.getClosingDate(),
                statement.getDueDate(),
                statement.getBalance(),
                Timestamp.from(statement.getCreatedAt()));
    }

    @Override
    public int update(Statement statement) {
        return jdbcTemplate.update(UPDATE,
                statement.getClosingDate(),
                statement.getDueDate(),
                statement.getBalance(),
                statement.getId(),
                statement.getUserId(),
                statement.getAccountId());
    }

    @Override
    public int deleteByIdAndUserIdAndAccountId(UUID id, UUID userId, UUID accountId) {
        return jdbcTemplate.update(DELETE, id, userId, accountId);
    }

    private static Optional<PaidStatement> first(List<PaidStatement> list) {
        return list.isEmpty() ? Optional.empty() : Optional.of(list.getFirst());
    }

    private static final RowMapper<PaidStatement> ROW_MAPPER = (rs, rowNum) -> new PaidStatement(
            Statement.builder()
                    .id(rs.getObject("id", UUID.class))
                    .userId(rs.getObject("user_id", UUID.class))
                    .accountId(rs.getObject("account_id", UUID.class))
                    .closingDate(rs.getObject("closing_date", LocalDate.class))
                    .dueDate(rs.getObject("due_date", LocalDate.class))
                    .balance(rs.getObject("balance", BigDecimal.class))
                    .createdAt(rs.getTimestamp("created_at").toInstant())
                    .build(),
            rs.getObject("paid", BigDecimal.class));
}
