-- Credit card statements (ZEN-063): one row per closed statement period, kept as history. Replaces the single,
-- hand-edited account.statement_balance (dropped; its values are not moved). The remaining amount of a statement is
-- not stored: the API computes it from the POSTED credits on the card after closing_date.
CREATE TABLE statement
(
    id           UUID PRIMARY KEY        DEFAULT uuidv7(),
    user_id      UUID           NOT NULL REFERENCES app_user (id) ON DELETE CASCADE,
    account_id   UUID           NOT NULL REFERENCES account (id) ON DELETE CASCADE,
    closing_date DATE           NOT NULL,
    due_date     DATE           NOT NULL,
    -- Amount billed at closing; positive = owed (a credit card's current_balance is negative when owed).
    balance      NUMERIC(19, 2) NOT NULL,
    created_at   TIMESTAMPTZ    NOT NULL DEFAULT now(),
    CONSTRAINT statement_due_after_closing CHECK (due_date >= closing_date)
);

-- One statement per card and closing date; also serves the per-account history (newest first) and the latest one.
CREATE UNIQUE INDEX statement_account_closing_idx ON statement (account_id, closing_date);
CREATE INDEX statement_user_id_idx ON statement (user_id);

ALTER TABLE account DROP COLUMN statement_balance;
