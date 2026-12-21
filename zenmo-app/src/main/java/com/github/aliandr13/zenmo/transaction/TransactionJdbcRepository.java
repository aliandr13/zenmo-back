package com.github.aliandr13.zenmo.transaction;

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
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

/**
 * JDBC implementation of TransactionRepository.
 */
@Repository
@RequiredArgsConstructor
public class TransactionJdbcRepository implements TransactionRepository {

    private static final String DELETE_BY_ID = "DELETE FROM transactions WHERE id = ? AND user_id = ?";
    private static final String DELETE_BY_TRANSFER_ID =
            "DELETE FROM transactions WHERE transfer_id = ? AND user_id = ?";
    // Postgres can't lock the nullable side of an outer join, so the locking read has no counterpart join.
    private static final String GET_BY_ID_AND_USER_FOR_UPDATE =
            "SELECT * FROM transactions WHERE id = ? AND user_id = ? FOR UPDATE";
    private static final String GET_BY_TRANSFER_ID_AND_USER =
            "SELECT * FROM transactions WHERE transfer_id = ? AND user_id = ? ORDER BY id";
    // Locks the legs in id order, so two requests on the same transfer cannot deadlock.
    private static final String GET_BY_TRANSFER_ID_AND_USER_FOR_UPDATE =
            "SELECT * FROM transactions WHERE transfer_id = ? AND user_id = ? ORDER BY id FOR UPDATE";

    private static final String GET_BY_LOAN_PAYMENT_ID_AND_USER =
            "SELECT * FROM transactions WHERE loan_payment_id = ? AND user_id = ? ORDER BY id";
    private static final String GET_BY_LOAN_PAYMENT_ID_AND_USER_FOR_UPDATE =
            "SELECT * FROM transactions WHERE loan_payment_id = ? AND user_id = ? ORDER BY id FOR UPDATE";
    private static final String DELETE_BY_LOAN_PAYMENT_ID =
            "DELETE FROM transactions WHERE loan_payment_id = ? AND user_id = ?";

    // List and get-by-id queries return each row plus the account of the other leg when the row is part of a
    // transfer (counterpart_account_id). The join is scoped to the user and uses transactions_transfer_id_idx.
    // List order: newest first, with a unique tie-breaker so LIMIT/OFFSET pages are deterministic (no row on two
    // pages or on none). Both legs of a transfer share date and created_at; sorting on the transfer id next keeps
    // them adjacent.
    private static final String GET_BY_ID_AND_USER =
            """
            SELECT t.*, p.account_id AS counterpart_account_id
            FROM transactions t
            LEFT JOIN transactions p ON p.transfer_id = t.transfer_id AND p.user_id = t.user_id AND p.id <> t.id
            WHERE t.id = ? AND t.user_id = ?
            """;
    private static final String GET_BY_USER =
            """
            SELECT t.*, p.account_id AS counterpart_account_id
            FROM transactions t
            LEFT JOIN transactions p ON p.transfer_id = t.transfer_id AND p.user_id = t.user_id AND p.id <> t.id
            WHERE t.user_id = ?
            ORDER BY t.transaction_date DESC, t.created_at DESC, COALESCE(t.transfer_id, t.id) DESC, t.id DESC
            LIMIT ? OFFSET ?
            """;
    private static final String GET_BY_USER_AND_ACCOUNT =
            """
            SELECT t.*, p.account_id AS counterpart_account_id
            FROM transactions t
            LEFT JOIN transactions p ON p.transfer_id = t.transfer_id AND p.user_id = t.user_id AND p.id <> t.id
            WHERE t.user_id = ? AND t.account_id = ?
            ORDER BY t.transaction_date DESC, t.created_at DESC, COALESCE(t.transfer_id, t.id) DESC, t.id DESC
            LIMIT ? OFFSET ?
            """;
    private static final String GET_BY_USER_AND_DATE =
            """
            SELECT t.*, p.account_id AS counterpart_account_id
            FROM transactions t
            LEFT JOIN transactions p ON p.transfer_id = t.transfer_id AND p.user_id = t.user_id AND p.id <> t.id
            WHERE t.user_id = ? AND t.transaction_date BETWEEN ? AND ?
            ORDER BY t.transaction_date DESC, t.created_at DESC, COALESCE(t.transfer_id, t.id) DESC, t.id DESC
            LIMIT ? OFFSET ?
            """;
    private static final String COUNT_BY_USER = "SELECT COUNT(1) FROM transactions WHERE user_id = ?";
    private static final String COUNT_BY_USER_AND_ACCOUNT =
            "SELECT COUNT(1) FROM transactions WHERE user_id = ? AND account_id = ?";
    private static final String COUNT_BY_USER_AND_DATE =
            "SELECT COUNT(1) FROM transactions WHERE user_id = ? AND transaction_date BETWEEN ? AND ?";
    private static final String SUM_PENDING_BY_USER_AND_ACCOUNT =
            "SELECT COALESCE(SUM(amount), 0) FROM transactions WHERE user_id = ? AND account_id = ? AND status = ?";
    private static final String SUM_POSTED_AFTER_BY_USER_AND_ACCOUNT =
            """
            SELECT COALESCE(SUM(amount), 0) FROM transactions
            WHERE user_id = ? AND account_id = ? AND status = ? AND COALESCE(post_date, transaction_date) > ?
            """;
    private static final String SUM_PENDING_BY_USER_GROUP_BY_ACCOUNT =
            """
            SELECT account_id, SUM(amount) AS total
            FROM transactions
            WHERE user_id = ? AND status = ?
            GROUP BY account_id
            """;
    private static final String INSERT =
            """
            INSERT INTO transactions (id, user_id, account_id, category_id, transaction_date, post_date, amount,
                                      currency, description, merchant, status, created_at, transfer_id,
                                      loan_payment_id, bill_id)
            VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
            """;
    private static final String UPDATE =
            """
            UPDATE transactions
            SET account_id = ?, category_id = ?, transaction_date = ?, post_date = ?, amount = ?, currency = ?,
                description = ?, merchant = ?, status = ?, bill_id = ?
            WHERE id = ? AND user_id = ?
            """;

    private final JdbcTemplate jdbcTemplate;

    @Override
    public Page<Transaction> findByUserIdOrderByTransactionDateDescCreatedAtDesc(UUID userId, Pageable pageable) {
        return paged(GET_BY_USER, COUNT_BY_USER, pageable, userId);
    }

    @Override
    public Page<Transaction> findByUserIdAndAccountIdOrderByTransactionDateDescCreatedAtDesc(
            UUID userId, UUID accountId, Pageable pageable) {
        return paged(GET_BY_USER_AND_ACCOUNT, COUNT_BY_USER_AND_ACCOUNT, pageable, userId, accountId);
    }

    @Override
    public Page<Transaction> findByUserIdAndTransactionDateBetweenOrderByTransactionDateDescCreatedAtDesc(
            UUID userId, LocalDate from, LocalDate to, Pageable pageable) {
        return paged(GET_BY_USER_AND_DATE, COUNT_BY_USER_AND_DATE, pageable, userId, from, to);
    }

    @Override
    public BigDecimal sumPendingByUserIdAndAccountId(UUID userId, UUID accountId) {
        return jdbcTemplate.queryForObject(SUM_PENDING_BY_USER_AND_ACCOUNT, BigDecimal.class,
                userId, accountId, TransactionStatus.PENDING.name());
    }

    @Override
    public BigDecimal sumPostedAfterByUserIdAndAccountId(UUID userId, UUID accountId, LocalDate date) {
        return jdbcTemplate.queryForObject(SUM_POSTED_AFTER_BY_USER_AND_ACCOUNT, BigDecimal.class,
                userId, accountId, TransactionStatus.POSTED.name(), date);
    }

    @Override
    public Map<UUID, BigDecimal> sumPendingByAccountForUserId(UUID userId) {
        Map<UUID, BigDecimal> totals = new HashMap<>();
        jdbcTemplate.query(SUM_PENDING_BY_USER_GROUP_BY_ACCOUNT,
                rs -> {
                    totals.put(rs.getObject("account_id", UUID.class), rs.getBigDecimal("total"));
                },
                userId, TransactionStatus.PENDING.name());
        return totals;
    }

    @Override
    public Optional<Transaction> findByIdAndUserId(UUID id, UUID userId) {
        List<Transaction> list = jdbcTemplate.query(GET_BY_ID_AND_USER, WITH_COUNTERPART_ROW_MAPPER, id, userId);
        return list.isEmpty() ? Optional.empty() : Optional.of(list.getFirst());
    }

    @Override
    public Optional<Transaction> findByIdAndUserIdForUpdate(UUID id, UUID userId) {
        List<Transaction> list = jdbcTemplate.query(GET_BY_ID_AND_USER_FOR_UPDATE, ROW_MAPPER, id, userId);
        return list.isEmpty() ? Optional.empty() : Optional.of(list.getFirst());
    }

    @Override
    public List<Transaction> findByTransferIdAndUserId(UUID transferId, UUID userId) {
        return jdbcTemplate.query(GET_BY_TRANSFER_ID_AND_USER, ROW_MAPPER, transferId, userId);
    }

    @Override
    public List<Transaction> findByTransferIdAndUserIdForUpdate(UUID transferId, UUID userId) {
        return jdbcTemplate.query(GET_BY_TRANSFER_ID_AND_USER_FOR_UPDATE, ROW_MAPPER, transferId, userId);
    }

    @Override
    public int deleteByTransferIdAndUserId(UUID transferId, UUID userId) {
        return jdbcTemplate.update(DELETE_BY_TRANSFER_ID, transferId, userId);
    }

    @Override
    public List<Transaction> findByLoanPaymentIdAndUserId(UUID loanPaymentId, UUID userId) {
        return jdbcTemplate.query(GET_BY_LOAN_PAYMENT_ID_AND_USER, ROW_MAPPER, loanPaymentId, userId);
    }

    @Override
    public List<Transaction> findByLoanPaymentIdAndUserIdForUpdate(UUID loanPaymentId, UUID userId) {
        return jdbcTemplate.query(GET_BY_LOAN_PAYMENT_ID_AND_USER_FOR_UPDATE, ROW_MAPPER, loanPaymentId, userId);
    }

    @Override
    public int deleteByLoanPaymentIdAndUserId(UUID loanPaymentId, UUID userId) {
        return jdbcTemplate.update(DELETE_BY_LOAN_PAYMENT_ID, loanPaymentId, userId);
    }

    @Override
    public void save(Transaction txn) {
        jdbcTemplate.update(INSERT,
                txn.getId(),
                txn.getUserId(),
                txn.getAccountId(),
                txn.getCategoryId(),
                txn.getTransactionDate(),
                txn.getPostDate(),
                txn.getAmount(),
                txn.getCurrency(),
                txn.getDescription(),
                txn.getMerchant(),
                txn.getStatus().name(),
                Timestamp.from(txn.getCreatedAt()),
                txn.getTransferId(),
                txn.getLoanPaymentId(),
                txn.getBillId());
    }

    @Override
    public int update(Transaction txn) {
        return jdbcTemplate.update(UPDATE,
                txn.getAccountId(),
                txn.getCategoryId(),
                txn.getTransactionDate(),
                txn.getPostDate(),
                txn.getAmount(),
                txn.getCurrency(),
                txn.getDescription(),
                txn.getMerchant(),
                txn.getStatus().name(),
                txn.getBillId(),
                txn.getId(),
                txn.getUserId());
    }

    @Override
    public int deleteByIdAndUserId(UUID id, UUID userId) {
        return jdbcTemplate.update(DELETE_BY_ID, id, userId);
    }

    private Page<Transaction> paged(String selectSql, String countSql, Pageable pageable, Object... params) {
        int page = pageable.getPageNumber();
        int size = pageable.getPageSize();
        Long total = jdbcTemplate.queryForObject(countSql, Long.class, params);
        if (total == null || total == 0) {
            return new PageImpl<>(List.of(), PageRequest.of(page, size), 0);
        }
        Object[] queryParams = new Object[params.length + 2];
        System.arraycopy(params, 0, queryParams, 0, params.length);
        queryParams[params.length] = size;
        queryParams[params.length + 1] = (long) page * size;
        List<Transaction> content = jdbcTemplate.query(selectSql, WITH_COUNTERPART_ROW_MAPPER, queryParams);
        return new PageImpl<>(content, PageRequest.of(page, size), total);
    }

    private static final RowMapper<Transaction> ROW_MAPPER = (rs, rowNum) -> map(rs).build();

    /**
     * For the list and get-by-id queries, which also return {@code counterpart_account_id}.
     */
    private static final RowMapper<Transaction> WITH_COUNTERPART_ROW_MAPPER = (rs, rowNum) -> map(rs)
            .counterpartAccountId(toUuid(rs.getString("counterpart_account_id")))
            .build();

    private static Transaction.TransactionBuilder map(ResultSet rs) throws SQLException {
        java.sql.Date postDate = rs.getDate("post_date");
        return Transaction.builder()
                .id(UUID.fromString(rs.getString("id")))
                .userId(UUID.fromString(rs.getString("user_id")))
                .accountId(UUID.fromString(rs.getString("account_id")))
                .categoryId(toUuid(rs.getString("category_id")))
                .transactionDate(rs.getDate("transaction_date").toLocalDate())
                .postDate(postDate == null ? null : postDate.toLocalDate())
                .amount(rs.getBigDecimal("amount"))
                .currency(rs.getString("currency"))
                .description(rs.getString("description"))
                .merchant(rs.getString("merchant"))
                .status(TransactionStatus.valueOf(rs.getString("status")))
                .createdAt(rs.getTimestamp("created_at").toInstant())
                .transferId(toUuid(rs.getString("transfer_id")))
                .loanPaymentId(toUuid(rs.getString("loan_payment_id")))
                .billId(toUuid(rs.getString("bill_id")));
    }

    private static UUID toUuid(String value) {
        return value == null ? null : UUID.fromString(value);
    }
}
