-- Expenses can be entered in a currency other than the group's (FS-054).
-- amount stays in the group's currency, so balances are unchanged; these
-- columns record what was entered and the rate used to convert it.

-- 1. The original amount and currency, the market rate, and the date of that rate
ALTER TABLE expenses
    ADD COLUMN original_currency VARCHAR(3),
    ADD COLUMN original_amount   BIGINT,
    ADD COLUMN exchange_rate     NUMERIC(24, 10),
    ADD COLUMN rate_date         DATE;

-- Existing expenses were entered in the group's currency
UPDATE expenses e
SET original_currency = g.currency,
    original_amount   = e.amount,
    exchange_rate     = 1,
    rate_date         = e.expense_date
FROM groups g
WHERE g.id = e.group_id;

ALTER TABLE expenses
    ALTER COLUMN original_currency SET NOT NULL,
    ALTER COLUMN original_amount SET NOT NULL,
    ALTER COLUMN exchange_rate SET NOT NULL,
    ALTER COLUMN rate_date SET NOT NULL,
    ADD CONSTRAINT chk_expenses_original_amount_positive CHECK (original_amount > 0),
    ADD CONSTRAINT chk_expenses_exchange_rate_positive CHECK (exchange_rate > 0);

-- 2. Each share in the original currency
ALTER TABLE expense_splits
    ADD COLUMN original_amount BIGINT;

-- Updating splits queues the deferred split-sum check, and PostgreSQL refuses to ALTER a table with
-- queued checks. Run them as each statement ends instead; the sums don't change, so they pass.
SET CONSTRAINTS ALL IMMEDIATE;

UPDATE expense_splits
SET original_amount = amount;

ALTER TABLE expense_splits
    ALTER COLUMN original_amount SET NOT NULL,
    ADD CONSTRAINT chk_splits_original_amount_positive CHECK (original_amount > 0);

-- 3. Keep small own-currency rates exact: 6 decimals left IDR to USD (0.000061...) with 2 significant digits
ALTER TABLE expense_splits
    ALTER COLUMN exchange_rate TYPE NUMERIC(24, 10);
