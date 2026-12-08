-- Credit card statements (ZEN-063): one row per closed statement period, kept as history. Replaces the single,
-- hand-edited account.statement_balance. The remaining amount of a statement is not stored: the API computes it from
-- the POSTED credits on the card after closing_date.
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

-- Move the existing statement balances: one statement per credit card with a non-zero balance, closed on the most
-- recent closing day before today (on the closing day itself the balance is still the previous bill), due on the
-- first payment due day after that. A day past the end of a month (e.g. 31 in April) falls on the month's last day.
-- Same rules as CreditCycle in zenmo-app.
INSERT INTO statement (user_id, account_id, closing_date, due_date, balance)
SELECT a.user_id, a.id, c.closing_date, d.due_date, a.statement_balance
FROM account a
CROSS JOIN LATERAL (
    SELECT MAX(day) AS closing_date
    FROM (SELECT (m::date + LEAST(a.closing_day,
                                  EXTRACT(DAY FROM m + INTERVAL '1 month' - INTERVAL '1 day')::int) - 1) AS day
          FROM generate_series(date_trunc('month', CURRENT_DATE) - INTERVAL '1 month',
                               date_trunc('month', CURRENT_DATE), INTERVAL '1 month') AS m) AS days
    WHERE day < CURRENT_DATE
) c
CROSS JOIN LATERAL (
    SELECT MIN(day) AS due_date
    FROM (SELECT (m::date + LEAST(a.payment_due_day,
                                  EXTRACT(DAY FROM m + INTERVAL '1 month' - INTERVAL '1 day')::int) - 1) AS day
          FROM generate_series(date_trunc('month', c.closing_date),
                               date_trunc('month', c.closing_date) + INTERVAL '1 month', INTERVAL '1 month') AS m) AS days
    WHERE day > c.closing_date
) d
WHERE a.type = 'CREDIT'
  AND a.statement_balance <> 0;

ALTER TABLE account DROP COLUMN statement_balance;
