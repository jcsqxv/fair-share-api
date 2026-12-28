-- Counted up whenever the content changes, so an edit made on an outdated one can be refused.
-- Everything already there starts at 1, as anything new does.
ALTER TABLE expenses
    ADD COLUMN version BIGINT NOT NULL DEFAULT 1;

ALTER TABLE recurring_expenses
    ADD COLUMN version BIGINT NOT NULL DEFAULT 1;
