package com.github.aliandr13.zenmo.user;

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
 * JDBC implementation of AppUserRepository.
 */
@Repository
@RequiredArgsConstructor
public class AppUserJdbcRepository implements AppUserRepository {

    private static final String GET_BY_EMAIL = "SELECT * FROM app_user WHERE email = ?";
    private static final String GET_BY_ID = "SELECT * FROM app_user WHERE id = ?";
    private static final String FOR_SHARE = " FOR SHARE";
    private static final String INSERT =
            """
            INSERT INTO app_user (id, email, password_hash, created_at, email_verified_at, time_zone)
            VALUES (?, ?, ?, ?, ?, ?)
            """;
    private static final String MARK_EMAIL_VERIFIED =
            "UPDATE app_user SET email_verified_at = COALESCE(email_verified_at, ?) WHERE id = ?";
    private static final String RESET_PASSWORD =
            """
            UPDATE app_user SET password_hash = ?, email_verified_at = COALESCE(email_verified_at, ?)
            WHERE id = ?
            """;

    private final JdbcTemplate jdbc;

    @Override
    public Optional<AppUser> findByEmail(String email) {
        List<AppUser> list = jdbc.query(GET_BY_EMAIL, ROW_MAPPER, email);
        return CollectionUtils.optionalFirst(list);
    }

    @Override
    public Optional<AppUser> findById(UUID id) {
        List<AppUser> list = jdbc.query(GET_BY_ID, ROW_MAPPER, id);
        return CollectionUtils.optionalFirst(list);
    }

    @Override
    public Optional<AppUser> findByEmailForShare(String email) {
        return CollectionUtils.optionalFirst(jdbc.query(GET_BY_EMAIL + FOR_SHARE, ROW_MAPPER, email));
    }

    @Override
    public Optional<AppUser> findByIdForShare(UUID id) {
        return CollectionUtils.optionalFirst(jdbc.query(GET_BY_ID + FOR_SHARE, ROW_MAPPER, id));
    }

    @Override
    public void save(AppUser user) {
        jdbc.update(INSERT,
                user.getId(),
                user.getEmail(),
                user.getPasswordHash(),
                Timestamp.from(user.getCreatedAt()),
                user.getEmailVerifiedAt() == null ? null : Timestamp.from(user.getEmailVerifiedAt()),
                user.getTimeZone()
        );
    }

    @Override
    public void markEmailVerified(UUID id, Instant verifiedAt) {
        jdbc.update(MARK_EMAIL_VERIFIED, Timestamp.from(verifiedAt), id);
    }

    @Override
    public void resetPassword(UUID id, String passwordHash, Instant verifiedAt) {
        jdbc.update(RESET_PASSWORD, passwordHash, Timestamp.from(verifiedAt), id);
    }

    /**
     * Converts a nullable timestamp column.
     */
    public static Instant toInstant(Timestamp timestamp) {
        return timestamp == null ? null : timestamp.toInstant();
    }

    private static final RowMapper<AppUser> ROW_MAPPER = (rs, rowNum) -> new AppUser(
            UUID.fromString(rs.getString("id")),
            rs.getString("email"),
            rs.getString("password_hash"),
            rs.getTimestamp("created_at").toInstant(),
            toInstant(rs.getTimestamp("email_verified_at")),
            rs.getString("time_zone"));

}
