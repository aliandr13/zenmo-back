package com.github.aliandr13.zenmo.email;

import com.github.aliandr13.zenmo.user.AppUser;
import com.github.aliandr13.zenmo.user.AppUserJdbcRepository;
import com.github.aliandr13.zenmo.utils.CollectionUtils;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

/**
 * JDBC implementation of EmailOutboxRepository.
 */
@Repository
@RequiredArgsConstructor
public class EmailOutboxJdbcRepository implements EmailOutboxRepository {

    private static final String INSERT =
            """
            INSERT INTO email_outbox (id, user_id, type, params, dedupe_key, next_attempt_at, created_at)
            VALUES (?, ?, ?, ?::jsonb, ?, ?, ?)
            ON CONFLICT (dedupe_key) DO NOTHING
            """;
    private static final String NTH_NEWEST_CREATED_AT =
            "SELECT created_at FROM email_outbox WHERE type = ? ORDER BY created_at DESC OFFSET ? LIMIT 1";
    private static final String CLAIM_NEXT =
            """
            UPDATE email_outbox e SET attempts = e.attempts + 1, next_attempt_at = ?
            FROM app_user u
            WHERE u.id = e.user_id
              AND e.id = (SELECT id FROM email_outbox
                          WHERE status = 'PENDING' AND next_attempt_at <= ? AND attempts < ?
                          ORDER BY next_attempt_at
                          LIMIT 1
                          FOR UPDATE SKIP LOCKED)
            RETURNING e.id, e.type, e.params, e.attempts,
                      e.user_id, u.email, u.password_hash, u.created_at AS user_created_at,
                      u.email_verified_at, u.time_zone
            """;
    private static final String MARK_SENT =
            "UPDATE email_outbox SET status = 'SENT', sent_at = ?, last_error = NULL WHERE id = ?";
    private static final String MARK_SKIPPED =
            """
            UPDATE email_outbox SET status = 'SKIPPED', last_error = NULL
            WHERE id = ? AND attempts = ? AND status = 'PENDING'
            """;
    private static final String SKIP_PENDING =
            """
            UPDATE email_outbox SET status = 'SKIPPED', last_error = NULL
            WHERE user_id = ? AND type = ? AND status = 'PENDING'
            """;
    private static final String SCHEDULE_RETRY =
            """
            UPDATE email_outbox SET next_attempt_at = ?, last_error = ?
            WHERE id = ? AND attempts = ? AND status = 'PENDING'
            """;
    private static final String MARK_FAILED =
            """
            UPDATE email_outbox SET status = 'FAILED', last_error = ?
            WHERE id = ? AND attempts = ? AND status = 'PENDING'
            """;
    private static final String FAIL_EXPIRED =
            """
            UPDATE email_outbox SET status = 'FAILED', last_error = COALESCE(last_error, 'Too old to send')
            WHERE status = 'PENDING' AND next_attempt_at <= ? AND created_at < ?
            """;
    private static final String FAIL_EXHAUSTED =
            """
            UPDATE email_outbox SET status = 'FAILED'
            WHERE status = 'PENDING' AND next_attempt_at <= ? AND attempts >= ?
            """;

    private final JdbcTemplate jdbc;

    @Override
    public boolean insert(UUID id, UUID userId, EmailType type, String params, String dedupeKey, Instant now) {
        Timestamp timestamp = Timestamp.from(now);
        return jdbc.update(INSERT, id, userId, type.name(), params, dedupeKey, timestamp, timestamp) > 0;
    }

    @Override
    public Optional<Instant> findNthNewestCreatedAt(EmailType type, int n) {
        List<Instant> list = jdbc.query(NTH_NEWEST_CREATED_AT,
                (rs, rowNum) -> rs.getTimestamp("created_at").toInstant(), type.name(), n - 1);
        return CollectionUtils.optionalFirst(list);
    }

    @Override
    public Optional<OutboxEmail> claimNext(Instant now, Instant leaseUntil, int maxAttempts) {
        List<OutboxEmail> list = jdbc.query(CLAIM_NEXT, ROW_MAPPER,
                Timestamp.from(leaseUntil), Timestamp.from(now), maxAttempts);
        return CollectionUtils.optionalFirst(list);
    }

    @Override
    public void markSent(UUID id, Instant sentAt) {
        jdbc.update(MARK_SENT, Timestamp.from(sentAt), id);
    }

    @Override
    public void markSkipped(OutboxEmail email) {
        jdbc.update(MARK_SKIPPED, email.id(), email.attempts());
    }

    @Override
    public void skipPending(UUID userId, EmailType type) {
        jdbc.update(SKIP_PENDING, userId, type.name());
    }

    @Override
    public void scheduleRetry(OutboxEmail email, Instant nextAttemptAt, String error) {
        jdbc.update(SCHEDULE_RETRY, Timestamp.from(nextAttemptAt), error, email.id(), email.attempts());
    }

    @Override
    public void markFailed(OutboxEmail email, String error) {
        jdbc.update(MARK_FAILED, error, email.id(), email.attempts());
    }

    @Override
    public int failExpired(Instant now, Instant createdBefore) {
        return jdbc.update(FAIL_EXPIRED, Timestamp.from(now), Timestamp.from(createdBefore));
    }

    @Override
    public int failExhausted(Instant now, int maxAttempts) {
        return jdbc.update(FAIL_EXHAUSTED, Timestamp.from(now), maxAttempts);
    }

    private static final RowMapper<OutboxEmail> ROW_MAPPER = (rs, rowNum) -> new OutboxEmail(
            rs.getObject("id", UUID.class),
            new AppUser(
                    rs.getObject("user_id", UUID.class),
                    rs.getString("email"),
                    rs.getString("password_hash"),
                    rs.getTimestamp("user_created_at").toInstant(),
                    AppUserJdbcRepository.toInstant(rs.getTimestamp("email_verified_at")),
                    rs.getString("time_zone")),
            rs.getString("type"),
            rs.getString("params"),
            rs.getInt("attempts"));
}
