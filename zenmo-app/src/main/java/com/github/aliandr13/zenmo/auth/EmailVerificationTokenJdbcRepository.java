package com.github.aliandr13.zenmo.auth;

import com.github.aliandr13.zenmo.utils.CollectionUtils;
import com.github.aliandr13.zenmo.utils.UuidUtils;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/**
 * JDBC implementation of EmailVerificationTokenRepository.
 */
@Repository
@RequiredArgsConstructor
public class EmailVerificationTokenJdbcRepository implements EmailVerificationTokenRepository {

    private static final String INSERT =
            """
            INSERT INTO email_verification_token (id, user_id, token_hash, expires_at, created_at)
            VALUES (?, ?, ?, ?, ?)
            """;
    private static final String FIND_USER_ID =
            "SELECT user_id FROM email_verification_token WHERE token_hash = ? AND expires_at > ?";
    private static final String DELETE = "DELETE FROM email_verification_token WHERE token_hash = ?";
    private static final String DELETE_BY_USER_ID = "DELETE FROM email_verification_token WHERE user_id = ?";
    private static final String DELETE_EXPIRED =
            "DELETE FROM email_verification_token WHERE user_id = ? AND expires_at < ?";

    private final JdbcTemplate jdbc;

    @Override
    public void save(UUID userId, String tokenHash, Instant expiresAt, Instant createdAt) {
        jdbc.update(INSERT, UuidUtils.uuidV7(), userId, tokenHash, Timestamp.from(expiresAt),
                Timestamp.from(createdAt));
    }

    @Override
    public Optional<UUID> findUserId(String tokenHash, Instant now) {
        List<UUID> list = jdbc.query(FIND_USER_ID, (rs, rowNum) -> rs.getObject("user_id", UUID.class),
                tokenHash, Timestamp.from(now));
        return CollectionUtils.optionalFirst(list);
    }

    @Override
    public boolean delete(String tokenHash) {
        return jdbc.update(DELETE, tokenHash) > 0;
    }

    @Override
    public void deleteByUserId(UUID userId) {
        jdbc.update(DELETE_BY_USER_ID, userId);
    }

    @Override
    public void deleteExpired(UUID userId, Instant now) {
        jdbc.update(DELETE_EXPIRED, userId, Timestamp.from(now));
    }
}
