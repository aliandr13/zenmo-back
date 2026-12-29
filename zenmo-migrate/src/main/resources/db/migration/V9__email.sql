-- Email (#77).

-- Null = address not confirmed; unconfirmed users can still log in.
ALTER TABLE app_user
    ADD COLUMN email_verified_at TIMESTAMPTZ,
    -- IANA zone from X-Time-Zone at registration, for emails sent without a request. Null = the API's default zone.
    ADD COLUMN time_zone         TEXT;

-- Emails to send. A row is written in the same transaction as the change it is about; a background worker sends
-- it later, so a mail outage never fails a request. The subject and body are not stored: they are rendered when the
-- email is sent. Never put a raw token (confirmation, password reset) in params.
CREATE TABLE email_outbox
(
    id              UUID PRIMARY KEY     DEFAULT uuidv7(),
    user_id         UUID        NOT NULL REFERENCES app_user (id) ON DELETE CASCADE,
    type            TEXT        NOT NULL,
    params          JSONB       NOT NULL DEFAULT '{}',
    -- Set when an email must be queued at most once, e.g. one monthly summary per user and month.
    dedupe_key      TEXT UNIQUE,
    -- SKIPPED = not needed any more when its turn came, e.g. the address was already confirmed.
    status          TEXT        NOT NULL DEFAULT 'PENDING',
    attempts        INTEGER     NOT NULL DEFAULT 0,
    -- While an email is being sent this is a few minutes ahead, so it is retried if the API stops halfway.
    next_attempt_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    last_error      TEXT,
    created_at      TIMESTAMPTZ NOT NULL DEFAULT now(),
    sent_at         TIMESTAMPTZ,
    CONSTRAINT email_outbox_params_check CHECK (jsonb_typeof(params) = 'object'),
    CONSTRAINT email_outbox_status_check CHECK (status IN ('PENDING', 'SENT', 'FAILED', 'SKIPPED')),
    CONSTRAINT email_outbox_sent_at_check CHECK ((status = 'SENT') = (sent_at IS NOT NULL))
);

-- The worker's queue.
CREATE INDEX email_outbox_pending_idx ON email_outbox (next_attempt_at) WHERE status = 'PENDING';
-- For the cascade when a user is deleted.
CREATE INDEX email_outbox_user_id_idx ON email_outbox (user_id);

-- One-time links sent by email. A user can have several: every send creates one, and all of the type are deleted once
-- one is used.
CREATE TABLE email_token
(
    id         UUID PRIMARY KEY     DEFAULT uuidv7(),
    user_id    UUID        NOT NULL REFERENCES app_user (id) ON DELETE CASCADE,
    -- What the link does, as in email_outbox.type. Always check it: a confirmation link must not reset a password.
    type       TEXT        NOT NULL,
    -- SHA-256 of the token; the token itself is only in the email.
    token_hash TEXT        NOT NULL UNIQUE,
    expires_at TIMESTAMPTZ NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    CONSTRAINT email_token_type_check CHECK (type IN ('VERIFY_EMAIL', 'PASSWORD_RESET'))
);

CREATE INDEX email_token_user_id_idx ON email_token (user_id);
