-- Convert to BIGINT (Assuming USD/Cents, multiply existing by 100)
ALTER TABLE expenses
    ALTER COLUMN amount TYPE BIGINT USING (amount * 100)::BIGINT;
ALTER TABLE expense_splits
    ALTER COLUMN amount TYPE BIGINT USING (amount * 100)::BIGINT;
ALTER TABLE settlements
    ALTER COLUMN amount TYPE BIGINT USING (amount * 100)::BIGINT;

-- Enforce positive amounts
ALTER TABLE expenses
    ADD CONSTRAINT chk_expenses_amount_positive CHECK (amount > 0);
ALTER TABLE expense_splits
    ADD CONSTRAINT chk_splits_amount_positive CHECK (amount > 0);
ALTER TABLE settlements
    ADD CONSTRAINT chk_settlements_amount_positive CHECK (amount > 0);

-- Enforce chronological dates
ALTER TABLE group_members
    ADD CONSTRAINT chk_member_dates CHECK (left_at IS NULL OR left_at >= joined_at);
