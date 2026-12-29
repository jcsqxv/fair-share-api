-- Someone named in an expense can object to it. What is on hold because of that is kept next to each share and
-- each payer's amount, so every balance only has to subtract it.
CREATE TABLE expense_objections
(
    id          UUID PRIMARY KEY NOT NULL,
    expense_id  UUID             NOT NULL REFERENCES expenses (id) ON DELETE CASCADE,
    user_id     UUID             NOT NULL REFERENCES users (id),
    reason      VARCHAR(500)     NOT NULL,
    created_at  TIMESTAMPTZ      NOT NULL,
    answer      VARCHAR(500),
    answered_by UUID REFERENCES users (id),
    answered_at TIMESTAMPTZ,
    insisted_at TIMESTAMPTZ,
    ended_at    TIMESTAMPTZ,
    end_reason  VARCHAR(20),
    CONSTRAINT chk_expense_objections_answer
        CHECK ((answer IS NULL) = (answered_at IS NULL) AND (answer IS NULL) = (answered_by IS NULL)),
    CONSTRAINT chk_expense_objections_insisted CHECK (insisted_at IS NULL OR answered_at IS NOT NULL),
    CONSTRAINT chk_expense_objections_end CHECK ((ended_at IS NULL) = (end_reason IS NULL)),
    CONSTRAINT chk_expense_objections_end_reason CHECK (end_reason IN ('ACCEPTED', 'EXPENSE_CHANGED'))
);

CREATE INDEX idx_expense_objections_expense_id ON expense_objections (expense_id);
-- Each person objects to an expense once at a time
CREATE UNIQUE INDEX uq_expense_objections_open ON expense_objections (expense_id, user_id) WHERE ended_at IS NULL;

-- changed_at: when the expense last changed for the person; empty while it is as it was added. Adding columns
-- with a constant default or none doesn't rewrite the table, so this is quick however many rows there are.
ALTER TABLE expense_splits
    ADD COLUMN on_hold    BIGINT NOT NULL DEFAULT 0,
    ADD COLUMN changed_at TIMESTAMPTZ,
    ADD CONSTRAINT chk_expense_splits_on_hold CHECK (on_hold BETWEEN 0 AND amount);

ALTER TABLE expense_payers
    ADD COLUMN on_hold    BIGINT NOT NULL DEFAULT 0,
    ADD COLUMN changed_at TIMESTAMPTZ,
    ADD CONSTRAINT chk_expense_payers_on_hold CHECK (on_hold BETWEEN 0 AND amount);

-- When a payment of the member's was last confirmed that left them owing nothing. Nobody has one from before this.
ALTER TABLE group_members
    ADD COLUMN settled_up_at TIMESTAMPTZ;

-- What is on hold must be the same for an expense's shares as for its payers, or balances wouldn't add up to
-- zero. Checked when the transaction ends, like the totals. Removing a row needs no check of its own: the
-- totals then require another one to take its place.
CREATE FUNCTION check_expense_on_hold_sum()
    RETURNS TRIGGER AS
$$
DECLARE
    shares_on_hold BIGINT;
    paid_on_hold   BIGINT;
BEGIN
    SELECT COALESCE(SUM(on_hold), 0) INTO shares_on_hold FROM expense_splits WHERE expense_id = NEW.expense_id AND deleted_at IS NULL;
    SELECT COALESCE(SUM(on_hold), 0) INTO paid_on_hold FROM expense_payers WHERE expense_id = NEW.expense_id;

    IF shares_on_hold != paid_on_hold THEN
        RAISE EXCEPTION 'Data Integrity Violation: Shares on hold (%) do not match payments on hold (%) for expense_id %', shares_on_hold, paid_on_hold, NEW.expense_id;
    END IF;

    RETURN NULL;
END;
$$ LANGUAGE plpgsql;

CREATE CONSTRAINT TRIGGER trg_enforce_split_on_hold_sum
    AFTER INSERT OR UPDATE OF on_hold
    ON expense_splits
    DEFERRABLE INITIALLY DEFERRED
    FOR EACH ROW
EXECUTE FUNCTION check_expense_on_hold_sum();

CREATE CONSTRAINT TRIGGER trg_enforce_payer_on_hold_sum
    AFTER INSERT OR UPDATE OF on_hold
    ON expense_payers
    DEFERRABLE INITIALLY DEFERRED
    FOR EACH ROW
EXECUTE FUNCTION check_expense_on_hold_sum();
