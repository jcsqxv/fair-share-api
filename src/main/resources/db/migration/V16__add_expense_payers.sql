-- Several people can pay towards one expense (FS-066). Who paid moves from expenses.payer_id into
-- expense_payers: one row per person, in the group's currency (amount) and the expense's own
-- (original_amount), like expense_splits.
CREATE TABLE expense_payers
(
    id              UUID PRIMARY KEY NOT NULL,
    expense_id      UUID             NOT NULL REFERENCES expenses (id) ON DELETE CASCADE,
    user_id         UUID             NOT NULL REFERENCES users (id),
    amount          BIGINT           NOT NULL,
    original_amount BIGINT           NOT NULL,
    CONSTRAINT chk_expense_payers_amount_positive CHECK (amount > 0),
    CONSTRAINT chk_expense_payers_original_amount_positive CHECK (original_amount > 0),
    CONSTRAINT uq_expense_payers_expense_user UNIQUE (expense_id, user_id)
);

CREATE INDEX idx_expense_payers_user_id ON expense_payers (user_id);

-- Until now one person paid the whole of every expense, deleted ones included
INSERT INTO expense_payers (id, expense_id, user_id, amount, original_amount)
SELECT gen_random_uuid(), id, payer_id, amount, original_amount
FROM expenses;

DROP INDEX idx_expenses_payer_id;
ALTER TABLE expenses
    DROP COLUMN payer_id;

-- An expense's payers, and its live shares, must each add up to its total. Both are checked when the
-- transaction ends, after an expense is added or its total changes, and after any payer or share is
-- added, changed or removed. Before V16 the shares were checked only when a share was added or changed,
-- so the database allowed an expense with no shares, or a new total with the old shares.

CREATE OR REPLACE FUNCTION check_expense_split_sum()
    RETURNS TRIGGER AS
$$
DECLARE
    target        UUID;
    expense_total BIGINT;
    splits_total  BIGINT;
BEGIN
    IF TG_TABLE_NAME = 'expenses' THEN
        target := NEW.id;
    ELSIF TG_OP = 'DELETE' THEN
        target := OLD.expense_id;
    ELSE
        target := NEW.expense_id;
    END IF;

    SELECT amount INTO expense_total FROM expenses WHERE id = target;
    -- The row was removed along with its expense
    IF NOT FOUND THEN
        RETURN NULL;
    END IF;

    SELECT COALESCE(SUM(amount), 0) INTO splits_total FROM expense_splits WHERE expense_id = target AND deleted_at IS NULL;

    IF expense_total != splits_total THEN
        RAISE EXCEPTION 'Data Integrity Violation: Expense amount (%) does not match sum of splits (%) for expense_id %', expense_total, splits_total, target;
    END IF;

    RETURN NULL;
END;
$$ LANGUAGE plpgsql;

CREATE OR REPLACE FUNCTION check_expense_payer_sum()
    RETURNS TRIGGER AS
$$
DECLARE
    target        UUID;
    expense_total BIGINT;
    payers_total  BIGINT;
BEGIN
    IF TG_TABLE_NAME = 'expenses' THEN
        target := NEW.id;
    ELSIF TG_OP = 'DELETE' THEN
        target := OLD.expense_id;
    ELSE
        target := NEW.expense_id;
    END IF;

    SELECT amount INTO expense_total FROM expenses WHERE id = target;
    IF NOT FOUND THEN
        RETURN NULL;
    END IF;

    SELECT COALESCE(SUM(amount), 0) INTO payers_total FROM expense_payers WHERE expense_id = target;

    IF expense_total != payers_total THEN
        RAISE EXCEPTION 'Data Integrity Violation: Expense amount (%) does not match sum of payers (%) for expense_id %', expense_total, payers_total, target;
    END IF;

    RETURN NULL;
END;
$$ LANGUAGE plpgsql;

DROP TRIGGER trg_enforce_split_sum ON expense_splits;

CREATE CONSTRAINT TRIGGER trg_enforce_split_sum
    AFTER INSERT OR UPDATE OR DELETE
    ON expense_splits
    DEFERRABLE INITIALLY DEFERRED
    FOR EACH ROW
EXECUTE FUNCTION check_expense_split_sum();

CREATE CONSTRAINT TRIGGER trg_enforce_expense_split_sum
    AFTER INSERT OR UPDATE OF amount
    ON expenses
    DEFERRABLE INITIALLY DEFERRED
    FOR EACH ROW
EXECUTE FUNCTION check_expense_split_sum();

CREATE CONSTRAINT TRIGGER trg_enforce_payer_sum
    AFTER INSERT OR UPDATE OR DELETE
    ON expense_payers
    DEFERRABLE INITIALLY DEFERRED
    FOR EACH ROW
EXECUTE FUNCTION check_expense_payer_sum();

CREATE CONSTRAINT TRIGGER trg_enforce_expense_payer_sum
    AFTER INSERT OR UPDATE OF amount
    ON expenses
    DEFERRABLE INITIALLY DEFERRED
    FOR EACH ROW
EXECUTE FUNCTION check_expense_payer_sum();
