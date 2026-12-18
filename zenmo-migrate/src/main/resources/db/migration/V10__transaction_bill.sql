-- Bill payments (#38): an expense linked to the bill it pays. The bill's paid state per cycle is computed on read from
-- the linked transactions. SET NULL, not CASCADE: deleting a bill keeps its payments as ordinary expenses.
ALTER TABLE transactions
    ADD COLUMN bill_id UUID REFERENCES bills (id) ON DELETE SET NULL,
    -- Only a plain expense pays a bill: not income, not a transfer leg, not a part of a loan payment.
    ADD CONSTRAINT transactions_bill_payment_check
        CHECK (bill_id IS NULL OR (amount < 0 AND transfer_id IS NULL AND loan_payment_id IS NULL));

-- For the paid state of a user's bills and for the ON DELETE SET NULL when a bill is deleted.
CREATE INDEX transactions_bill_id_idx ON transactions (bill_id, transaction_date) WHERE bill_id IS NOT NULL;
