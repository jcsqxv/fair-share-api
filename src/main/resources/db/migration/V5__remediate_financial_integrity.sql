-- 1. Propagate soft deletes
ALTER TABLE expense_splits
    ADD COLUMN deleted_at TIMESTAMPTZ;

-- 2. Enforce ledger sum at transaction commit time
CREATE OR REPLACE FUNCTION check_expense_split_sum()
    RETURNS TRIGGER AS
$$
DECLARE
    expense_total DECIMAL(12, 2);
    splits_total  DECIMAL(12, 2);
BEGIN
    SELECT amount INTO expense_total FROM expenses WHERE id = NEW.expense_id;
    SELECT COALESCE(SUM(amount), 0) INTO splits_total FROM expense_splits WHERE expense_id = NEW.expense_id AND deleted_at IS NULL;

    IF expense_total != splits_total THEN
        RAISE EXCEPTION 'Data Integrity Violation: Expense amount (%) does not match sum of splits (%) for expense_id %', expense_total, splits_total, NEW.expense_id;
    END IF;

    RETURN NEW;
END;
$$ LANGUAGE plpgsql;

CREATE CONSTRAINT TRIGGER trg_enforce_split_sum
    AFTER INSERT OR UPDATE
    ON expense_splits
    DEFERRABLE INITIALLY DEFERRED
    FOR EACH ROW
EXECUTE FUNCTION check_expense_split_sum();
