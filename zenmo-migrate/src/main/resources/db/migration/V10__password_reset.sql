-- Password reset links sent by email (#65). Like email_verification_token: every send creates one, and all of a user's
-- are deleted once one is used.
CREATE TABLE password_reset_token
(
    id         UUID PRIMARY KEY     DEFAULT uuidv7(),
    user_id    UUID        NOT NULL REFERENCES app_user (id) ON DELETE CASCADE,
    -- SHA-256 of the token; the token itself is only in the email.
    token_hash TEXT        NOT NULL UNIQUE,
    expires_at TIMESTAMPTZ NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE INDEX password_reset_token_user_id_idx ON password_reset_token (user_id);
