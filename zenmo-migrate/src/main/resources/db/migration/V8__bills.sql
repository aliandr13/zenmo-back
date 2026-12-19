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
    -- Paid-state tracking start (#38): cycles due on or before its day count as paid, so a bill is OVERDUE only for
    -- a due date after it. The API sets it to created_at, and to now when the due day changes.
    tracked_since   TIMESTAMPTZ    NOT NULL DEFAULT now(),
    CONSTRAINT bills_due_day_check CHECK (due_day BETWEEN 1 AND 31),
    CONSTRAINT bills_expected_amount_check CHECK (expected_amount > 0)
);

-- Bill names are unique per user, ignoring case; also serves the per-user list.
CREATE UNIQUE INDEX bills_unique_lower_name_per_user ON bills (user_id, LOWER(name));
-- For the ON DELETE SET NULL when an account is deleted.
CREATE INDEX bills_account_id_idx ON bills (account_id) WHERE account_id IS NOT NULL;

-- Bill payments (#38): an expense linked to the bill it pays. The bill's paid state per cycle is computed on read from
-- the linked transactions. SET NULL, not CASCADE: deleting a bill keeps its payments as ordinary expenses. Added here,
-- not in V5: it references bills, and its check uses loan_payment_id (V7).
ALTER TABLE transactions
    ADD COLUMN bill_id UUID REFERENCES bills (id) ON DELETE SET NULL,
    -- Only a plain expense pays a bill: not income, not a transfer leg, not a part of a loan payment.
    ADD CONSTRAINT transactions_bill_payment_check
        CHECK (bill_id IS NULL OR (amount < 0 AND transfer_id IS NULL AND loan_payment_id IS NULL));

-- For the paid state of a user's bills and for the ON DELETE SET NULL when a bill is deleted.
CREATE INDEX transactions_bill_id_idx ON transactions (bill_id, transaction_date) WHERE bill_id IS NOT NULL;
