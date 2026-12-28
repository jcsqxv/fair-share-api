-- 1. Add currency tracking columns to expense_splits
ALTER TABLE expense_splits
    ADD COLUMN target_currency VARCHAR(3)     NOT NULL,
    ADD COLUMN exchange_rate   DECIMAL(19, 6) NOT NULL;

-- 2. Convert DECIMAL amounts to BIGINT (minor units)
ALTER TABLE expenses
    ALTER COLUMN amount TYPE BIGINT USING amount::BIGINT;

ALTER TABLE expense_splits
    ALTER COLUMN amount TYPE BIGINT USING amount::BIGINT;

ALTER TABLE settlements
    ALTER COLUMN amount TYPE BIGINT USING amount::BIGINT;

-- 3. Update the constraint trigger to enforce BIGINT mathematics
CREATE OR REPLACE FUNCTION check_expense_split_sum()
    RETURNS TRIGGER AS
$$
DECLARE
    expense_total BIGINT;
    splits_total  BIGINT;
BEGIN
    SELECT amount INTO expense_total FROM expenses WHERE id = NEW.expense_id;
    SELECT COALESCE(SUM(amount), 0) INTO splits_total FROM expense_splits WHERE expense_id = NEW.expense_id AND deleted_at IS NULL;

    IF expense_total != splits_total THEN
        RAISE EXCEPTION 'Data Integrity Violation: Expense amount (%) does not match sum of splits (%) for expense_id %', expense_total, splits_total, NEW.expense_id;
    END IF;

    RETURN NEW;
END;
$$ LANGUAGE plpgsql;
