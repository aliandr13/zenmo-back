-- Emails to send (#77). A row is written in the same transaction as the change it is about; a background worker sends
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
    status          TEXT        NOT NULL DEFAULT 'PENDING',
    attempts        INTEGER     NOT NULL DEFAULT 0,
    -- While an email is being sent this is a few minutes ahead, so it is retried if the API stops halfway.
    next_attempt_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    last_error      TEXT,
    created_at      TIMESTAMPTZ NOT NULL DEFAULT now(),
    sent_at         TIMESTAMPTZ,
    CONSTRAINT email_outbox_params_check CHECK (jsonb_typeof(params) = 'object'),
    CONSTRAINT email_outbox_status_check CHECK (status IN ('PENDING', 'SENT', 'FAILED')),
    CONSTRAINT email_outbox_sent_at_check CHECK ((status = 'SENT') = (sent_at IS NOT NULL))
);

-- The worker's queue.
CREATE INDEX email_outbox_pending_idx ON email_outbox (next_attempt_at) WHERE status = 'PENDING';
-- For the cascade when a user is deleted.
CREATE INDEX email_outbox_user_id_idx ON email_outbox (user_id);
