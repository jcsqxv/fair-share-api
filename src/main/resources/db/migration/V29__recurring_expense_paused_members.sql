-- The people a recurring expense was paused for, because they had left the group. Its reason is written
-- with their current names when it is shown, so a renamed or deleted person is never shown by an old name.
-- Expenses paused before keep their reason as written.
ALTER TABLE recurring_expenses ADD COLUMN paused_member_ids UUID[];
ALTER TABLE recurring_expenses
    ADD CONSTRAINT chk_recurring_expenses_paused_members CHECK (paused_member_ids IS NULL OR status = 'PAUSED');
