ALTER TABLE policies ADD COLUMN next_billing_date DATE;
-- Legacy ACTIVE policies have no payment history: start at the next future due date.
UPDATE policies
SET next_billing_date = (
    date_trunc('month', CURRENT_TIMESTAMP AT TIME ZONE 'America/Recife')::date
    + (due_day - 1)
    + CASE WHEN due_day <= extract(day FROM CURRENT_TIMESTAMP AT TIME ZONE 'America/Recife')
           THEN INTERVAL '1 month' ELSE INTERVAL '0 month' END
)::date;
ALTER TABLE policies ALTER COLUMN next_billing_date SET NOT NULL;

CREATE TABLE billing_cycles (
    id UUID PRIMARY KEY,
    policy_id UUID NOT NULL REFERENCES policies(id),
    due_date DATE NOT NULL,
    amount NUMERIC(10,2) NOT NULL CHECK (amount > 0),
    currency VARCHAR(3) NOT NULL CHECK (currency = 'BRL'),
    paid_at TIMESTAMP WITH TIME ZONE,
    CONSTRAINT uq_billing_cycle_due UNIQUE (policy_id, due_date)
);

-- Preserve known outstanding debt; reconcile these inferred cycles before enabling jobs.
INSERT INTO billing_cycles (id, policy_id, due_date, amount, currency)
SELECT gen_random_uuid(), id,
       (date_trunc('month', COALESCE(suspended_at, CURRENT_TIMESTAMP AT TIME ZONE 'America/Recife'))::date
        + (due_day - 1)
        - CASE WHEN due_day > extract(day FROM COALESCE(suspended_at, CURRENT_TIMESTAMP AT TIME ZONE 'America/Recife'))
               THEN INTERVAL '1 month' ELSE INTERVAL '0 month' END)::date,
       monthly_premium, 'BRL'
FROM policies WHERE status IN ('PENDING_PAYMENT', 'SUSPENDED');

CREATE TABLE payment_receipts (
    transaction_id VARCHAR(128) PRIMARY KEY,
    policy_id UUID NOT NULL REFERENCES policies(id),
    billing_cycle_id UUID NOT NULL UNIQUE REFERENCES billing_cycles(id),
    amount NUMERIC(10,2) NOT NULL CHECK (amount > 0),
    currency VARCHAR(3) NOT NULL CHECK (currency = 'BRL'),
    received_at TIMESTAMP WITH TIME ZONE NOT NULL
);

CREATE INDEX idx_policies_billing ON policies (next_billing_date, id) WHERE status <> 'CANCELED';
CREATE INDEX idx_policies_cancellation ON policies (suspended_at, id) WHERE status = 'SUSPENDED';
CREATE INDEX idx_cycles_unpaid ON billing_cycles (policy_id, due_date) WHERE paid_at IS NULL;
