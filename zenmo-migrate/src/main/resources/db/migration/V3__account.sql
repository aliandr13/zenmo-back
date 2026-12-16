CREATE TABLE account
(
    id                UUID PRIMARY KEY        DEFAULT gen_random_uuid(),
    user_id           UUID           NOT NULL REFERENCES app_user (id) ON DELETE CASCADE,
    name              TEXT           NOT NULL,
    type              TEXT           NOT NULL,
    currency          VARCHAR(3)     NOT NULL,
    credit_limit      NUMERIC(19, 2),
    current_balance   NUMERIC(19, 2) NOT NULL DEFAULT 0,
    statement_balance NUMERIC(19, 2) NOT NULL DEFAULT 0,
    payment_due_day   INTEGER,
    closing_day       INTEGER,
    archived          BOOLEAN        NOT NULL DEFAULT FALSE,
    created_at        TIMESTAMPTZ    NOT NULL DEFAULT now(),
    -- LOAN only (issue #21): the amount borrowed, the day the loan started, the regular payment (optional). A loan's
    -- balance is negative while owed and starts at -loan_amount; its payments live in loan_payments (V7).
    loan_amount       NUMERIC(19, 2),
    loan_start_date   DATE,
    monthly_payment   NUMERIC(19, 2),
    CONSTRAINT account_type_check CHECK (type IN ('CHECKING', 'CASH', 'CREDIT', 'SAVINGS', 'LOAN')),
    -- A credit card needs a payment due day, a loan may have one, other types have none.
    CONSTRAINT account_payment_due_day_check CHECK (
        (type NOT IN ('CREDIT', 'LOAN') AND payment_due_day IS NULL)
            OR (type = 'CREDIT' AND payment_due_day IS NOT NULL AND payment_due_day >= 1 AND payment_due_day <= 31)
            OR (type = 'LOAN' AND (payment_due_day IS NULL OR (payment_due_day >= 1 AND payment_due_day <= 31)))
        ),
    CONSTRAINT account_closing_day_check CHECK (
        (type <> 'CREDIT' AND closing_day IS NULL)
            OR (type = 'CREDIT' AND closing_day IS NOT NULL AND closing_day >= 1 AND closing_day <= 31)
        ),
    -- Loan fields: amount and start date required for a loan, all NULL for every other type.
    CONSTRAINT account_loan_fields_check CHECK (
        (type <> 'LOAN' AND loan_amount IS NULL AND loan_start_date IS NULL AND monthly_payment IS NULL)
            OR (type = 'LOAN' AND loan_amount IS NOT NULL AND loan_amount > 0 AND loan_start_date IS NOT NULL
                AND (monthly_payment IS NULL OR monthly_payment > 0))
        )
);

CREATE INDEX account_user_id_idx ON account (user_id);
-- Account names are unique per user and type, ignoring case (AccountService trims names before saving).
CREATE UNIQUE INDEX account_unique_lower_name_type_per_user ON account (user_id, LOWER(name), type);
