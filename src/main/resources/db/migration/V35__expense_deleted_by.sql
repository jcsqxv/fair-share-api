-- Who deleted an expense, shown on it with when. Constraints come first, as PostgreSQL refuses to ALTER
-- a table with checks still queued by an update.
ALTER TABLE expenses
    ADD COLUMN deleted_by UUID REFERENCES users (id),
    ADD CONSTRAINT chk_expenses_deleted_by CHECK (deleted_by IS NULL OR deleted_at IS NOT NULL);

-- Expenses deleted before this: whoever the activity last recorded deleting them, if it did
UPDATE expenses e
SET deleted_by = last_deletion.actor_id
FROM (SELECT DISTINCT ON (a.resource_id) a.resource_id, a.actor_id
      FROM audit_logs a
      WHERE a.action = 'EXPENSE_DELETED'
      ORDER BY a.resource_id, a.timestamp DESC) last_deletion
WHERE last_deletion.resource_id = e.id
  AND e.deleted_at IS NOT NULL
  AND EXISTS (SELECT 1 FROM users u WHERE u.id = last_deletion.actor_id);
