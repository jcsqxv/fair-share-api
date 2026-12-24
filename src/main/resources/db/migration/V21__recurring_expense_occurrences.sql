-- FS-067: each expense a recurring expense creates links to it, with the day it fell due. The pair is
-- unique, deleted expenses included, so a rerun of the daily job never creates a period twice.
ALTER TABLE expenses
    ADD COLUMN recurring_expense_id UUID REFERENCES recurring_expenses (id),
    ADD COLUMN occurrence_date      DATE;

ALTER TABLE expenses
    ADD CONSTRAINT chk_expenses_occurrence
        CHECK ((recurring_expense_id IS NULL) = (occurrence_date IS NULL)),
    ADD CONSTRAINT uq_expenses_occurrence UNIQUE (recurring_expense_id, occurrence_date);
