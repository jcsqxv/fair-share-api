-- One live share per person per expense (FS-025). The API refuses a participant listed twice; this
-- backs it up in the database. Deleted shares are left out, as the split-sum check leaves them out.
CREATE UNIQUE INDEX uq_expense_splits_expense_user ON expense_splits (expense_id, user_id) WHERE deleted_at IS NULL;
