-- expenses
CREATE INDEX idx_expenses_group_id ON expenses (group_id);
CREATE INDEX idx_expenses_payer_id ON expenses (payer_id);
CREATE INDEX idx_expenses_expense_date ON expenses (expense_date);
CREATE INDEX idx_expenses_deleted_at ON expenses (deleted_at);

-- expense_splits
CREATE INDEX idx_expense_splits_expense_id ON expense_splits (expense_id);
CREATE INDEX idx_expense_splits_user_id ON expense_splits (user_id);

-- settlements
CREATE INDEX idx_settlements_group_id ON settlements (group_id);
CREATE INDEX idx_settlements_payer_id ON settlements (payer_id);
CREATE INDEX idx_settlements_recipient_id ON settlements (recipient_id);
CREATE INDEX idx_settlements_status ON settlements (status);

-- notifications
CREATE INDEX idx_notifications_user_id_read ON notifications (user_id, read);
