-- Registration confirmation (#77). Null = not confirmed; unconfirmed users can still log in.
ALTER TABLE app_user
    ADD COLUMN email_verified_at TIMESTAMPTZ,
    -- IANA zone from X-Time-Zone at registration, for emails sent without a request. Null = the API's default zone.
    ADD COLUMN time_zone         TEXT;

-- Links sent by email. A user can have several: every send creates one, and all of them are deleted once one is used.
CREATE TABLE email_verification_token
(
    id         UUID PRIMARY KEY     DEFAULT uuidv7(),
    user_id    UUID        NOT NULL REFERENCES app_user (id) ON DELETE CASCADE,
    -- SHA-256 of the token; the token itself is only in the email.
    token_hash TEXT        NOT NULL UNIQUE,
    expires_at TIMESTAMPTZ NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE INDEX email_verification_token_user_id_idx ON email_verification_token (user_id);
