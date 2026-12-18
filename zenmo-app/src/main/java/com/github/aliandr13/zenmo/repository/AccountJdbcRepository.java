package com.github.aliandr13.zenmo.repository;

import com.github.aliandr13.zenmo.account.Account;
import com.github.aliandr13.zenmo.account.AccountColumn;
import com.github.aliandr13.zenmo.account.AccountType;
import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.StringJoiner;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

/**
 * JDBC implementation of AccountRepository.
 */
@Repository
@RequiredArgsConstructor
public class AccountJdbcRepository implements AccountRepository {

    private static final String GET_BY_USER_ID = "SELECT * FROM account WHERE user_id = ? ORDER BY created_at DESC";
    private static final String GET_BY_ID_AND_USER = "SELECT * FROM account WHERE id = ? AND user_id = ?";
    private static final String GET_BY_ID_AND_USER_FOR_UPDATE =
            "SELECT * FROM account WHERE id = ? AND user_id = ? FOR NO KEY UPDATE";
    private static final String GET_BY_ID_AND_USER_FOR_SHARE =
            "SELECT * FROM account WHERE id = ? AND user_id = ? FOR SHARE";
    private static final String DELETE_BY_ID_AND_USER_ID = "DELETE FROM account WHERE id = ? AND user_id = ?";
    private static final String INSERT =
            """
            INSERT INTO account (id, user_id, name, type, currency, credit_limit, current_balance, payment_due_day,
                                 closing_day, archived, created_at, loan_amount, loan_start_date, monthly_payment)
            VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
            """;
    /** {@code %s} is the SET list built by {@link #updateColumns} from fixed {@link AccountColumn} names. */
    private static final String UPDATE_COLUMNS = "UPDATE account SET %s WHERE id = ? AND user_id = ?";
    private static final String ADJUST_BALANCE =
            "UPDATE account SET current_balance = current_balance + ? WHERE id = ? AND user_id = ?";

    private final JdbcTemplate jdbcTemplate;

    @Override
    public List<Account> findByUserIdOrderByCreatedDesc(final UUID userId) {
        return jdbcTemplate.query(GET_BY_USER_ID, ROW_MAPPER, userId);
    }

    @Override
    public Optional<Account> findByIdAndUserId(UUID id, UUID userId) {
        List<Account> list = jdbcTemplate.query(GET_BY_ID_AND_USER, ROW_MAPPER, id, userId);
        return list.isEmpty() ? Optional.empty() : Optional.of(list.getFirst());
    }

    @Override
    public Optional<Account> findByIdAndUserIdForUpdate(UUID id, UUID userId) {
        List<Account> list = jdbcTemplate.query(GET_BY_ID_AND_USER_FOR_UPDATE, ROW_MAPPER, id, userId);
        return list.isEmpty() ? Optional.empty() : Optional.of(list.getFirst());
    }

    @Override
    public Optional<Account> findByIdAndUserIdForShare(UUID id, UUID userId) {
        return jdbcTemplate.query(GET_BY_ID_AND_USER_FOR_SHARE, ROW_MAPPER, id, userId).stream().findFirst();
    }

    @Override
    public void save(Account account) {
        jdbcTemplate.update(INSERT,
                account.getId(),
                account.getUserId(),
                account.getName(),
                account.getType().name(),
                account.getCurrency(),
                account.getCreditLimit(),
                account.getCurrentBalance(),
                account.getPaymentDueDay(),
                account.getClosingDay(),
                account.isArchived(),
                Timestamp.from(account.getCreatedAt()),
                account.getLoanAmount(),
                account.getLoanStartDate(),
                account.getMonthlyPayment()
        );
    }

    @Override
    public int updateColumns(UUID id, UUID userId, Map<AccountColumn, ?> changes) {
        if (changes.isEmpty()) {
            throw new IllegalArgumentException("No account columns to update");
        }
        StringJoiner set = new StringJoiner(", ");
        List<Object> args = new ArrayList<>(changes.size() + 2);
        // Enum order whatever the map type, so the same set of columns always gives the same SQL.
        for (AccountColumn column : AccountColumn.values()) {
            if (changes.containsKey(column)) {
                set.add(column.column() + " = ?");
                Object value = changes.get(column);
                args.add(value instanceof Enum<?> e ? e.name() : value);
            }
        }
        args.add(id);
        args.add(userId);
        return jdbcTemplate.update(UPDATE_COLUMNS.formatted(set), args.toArray());
    }

    @Override
    public int adjustBalance(UUID id, UUID userId, BigDecimal delta) {
        return jdbcTemplate.update(ADJUST_BALANCE, delta, id, userId);
    }

    @Override
    public int deleteByIdAndUserId(UUID id, UUID userId) {
        return jdbcTemplate.update(DELETE_BY_ID_AND_USER_ID, id, userId);
    }

    private static final RowMapper<Account> ROW_MAPPER = (rs, rowNum) -> Account.builder()
            .id(UUID.fromString(rs.getString("id")))
            .userId(UUID.fromString(rs.getString("user_id")))
            .name(rs.getString("name"))
            .type(AccountType.valueOf(rs.getString("type")))
            .currency(rs.getString("currency"))
            .creditLimit(rs.getObject("credit_limit", BigDecimal.class))
            .currentBalance(rs.getObject("current_balance", BigDecimal.class))
            .paymentDueDay(rs.getObject("payment_due_day", Integer.class))
            .closingDay(rs.getObject("closing_day", Integer.class))
            .archived(rs.getBoolean("archived"))
            .loanAmount(rs.getObject("loan_amount", BigDecimal.class))
            .loanStartDate(rs.getObject("loan_start_date", LocalDate.class))
            .monthlyPayment(rs.getObject("monthly_payment", BigDecimal.class))
            .createdAt(rs.getTimestamp("created_at").toInstant())
            .build();
}
