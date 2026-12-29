-- Indexes that only cost time when rows are written.

-- Nothing searches inside the audit log's values. The table is partitioned, so this drops them in every partition.
DROP INDEX IF EXISTS idx_audit_logs_before_gin;
DROP INDEX IF EXISTS idx_audit_logs_after_gin;

-- The same as uq_settlements_pending_pair, which stays
DROP INDEX IF EXISTS uq_settlement_pending;

-- The unique index on code already finds an invite
DROP INDEX IF EXISTS idx_group_invites_code_active;

-- uq_expense_photos_expense_sha256 begins with the same column
DROP INDEX IF EXISTS idx_expense_photos_expense_id;

-- No query looks for a status or a date alone
DROP INDEX IF EXISTS idx_settlements_status;
DROP INDEX IF EXISTS idx_expenses_expense_date;
