-- Recurring monthly bills (#24): phone, rent, electricity ... The next due date is not stored: the API computes it
-- from due_day and today. A due day past the end of a month falls on the month's last day.
CREATE TABLE bills
(
    id              UUID PRIMARY KEY        DEFAULT uuidv7(),
    user_id         UUID           NOT NULL REFERENCES app_user (id) ON DELETE CASCADE,
    name            TEXT           NOT NULL,
    due_day         SMALLINT       NOT NULL,
    expected_amount NUMERIC(19, 2) NOT NULL,
    currency        VARCHAR(3)     NOT NULL,
    -- Optional paying account. Deleting the account keeps the bill, without one.
    account_id      UUID REFERENCES account (id) ON DELETE SET NULL,
    created_at      TIMESTAMPTZ    NOT NULL DEFAULT now(),
    CONSTRAINT bills_due_day_check CHECK (due_day BETWEEN 1 AND 31),
    CONSTRAINT bills_expected_amount_check CHECK (expected_amount > 0)
);

-- Bill names are unique per user, ignoring case; also serves the per-user list.
CREATE UNIQUE INDEX bills_unique_lower_name_per_user ON bills (user_id, LOWER(name));
-- For the ON DELETE SET NULL when an account is deleted.
CREATE INDEX bills_account_id_idx ON bills (account_id) WHERE account_id IS NOT NULL;
