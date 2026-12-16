-- Loans (issue #21): an installment loan is an account of type LOAN. Its balance is negative while owed and starts at
-- -loan_amount; each loan payment lowers it by the principal only (total paid in, interest charged back).
ALTER TABLE account
    ADD COLUMN loan_amount     NUMERIC(19, 2),
    ADD COLUMN loan_start_date DATE,
    ADD COLUMN monthly_payment NUMERIC(19, 2);

ALTER TABLE account DROP CONSTRAINT account_type_check;
ALTER TABLE account
    ADD CONSTRAINT account_type_check CHECK (type IN ('CHECKING', 'CASH', 'CREDIT', 'SAVINGS', 'LOAN'));

-- A credit card needs a payment due day; a loan may have one; other types have none.
ALTER TABLE account DROP CONSTRAINT account_payment_due_day_check;
ALTER TABLE account
    ADD CONSTRAINT account_payment_due_day_check CHECK (
        (type NOT IN ('CREDIT', 'LOAN') AND payment_due_day IS NULL)
            OR (type = 'CREDIT' AND payment_due_day IS NOT NULL)
            OR type = 'LOAN'
        ),
    ADD CONSTRAINT account_payment_due_day_range CHECK (payment_due_day >= 1 AND payment_due_day <= 31);

-- Loan fields: required (amount and start date) for a loan only, NULL for every other type.
ALTER TABLE account
    ADD CONSTRAINT account_loan_fields_check CHECK (
        (type <> 'LOAN' AND loan_amount IS NULL AND loan_start_date IS NULL AND monthly_payment IS NULL)
            OR (type = 'LOAN' AND loan_amount IS NOT NULL AND loan_amount > 0 AND loan_start_date IS NOT NULL
                AND (monthly_payment IS NULL OR monthly_payment > 0))
        );

-- One payment of a loan. Principal = total - interest is not stored. The money moves in transactions that carry
-- loan_payment_id: either a transfer (from account -> loan, for the total) or a single positive transaction on the
-- loan (payments made before the app tracked the paying account), plus a negative interest transaction on the loan
-- when interest > 0. All of them share the payment's status and dates.
CREATE TABLE loan_payments
(
    id           UUID PRIMARY KEY        DEFAULT uuidv7(),
    user_id      UUID           NOT NULL REFERENCES app_user (id) ON DELETE CASCADE,
    account_id   UUID           NOT NULL REFERENCES account (id) ON DELETE CASCADE,
    payment_date DATE           NOT NULL,
    post_date    DATE,
    status       TEXT           NOT NULL,
    total        NUMERIC(19, 2) NOT NULL,
    interest     NUMERIC(19, 2) NOT NULL,
    created_at   TIMESTAMPTZ    NOT NULL DEFAULT now(),
    CONSTRAINT loan_payments_total_positive CHECK (total > 0),
    CONSTRAINT loan_payments_interest_range CHECK (interest >= 0 AND interest <= total)
);

-- Per-loan history (oldest first for the running remaining amount, read newest first).
CREATE INDEX loan_payments_account_date_idx ON loan_payments (account_id, payment_date, created_at);
CREATE INDEX loan_payments_user_id_idx ON loan_payments (user_id);

-- SET NULL, not CASCADE: when the loan account is deleted, the outgoing transfer leg on the paying account stays as
-- an incomplete transfer (deletable through /api/transfers, which reverses its balance), as for any transfer.
ALTER TABLE transactions
    ADD COLUMN loan_payment_id UUID REFERENCES loan_payments (id) ON DELETE SET NULL;

CREATE INDEX transactions_loan_payment_id_idx ON transactions (loan_payment_id) WHERE loan_payment_id IS NOT NULL;
