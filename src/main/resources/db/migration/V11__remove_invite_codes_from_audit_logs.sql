-- Invite audit snapshots used to include the live invite code, which let anyone
-- who could read the audit log join the group. Remove it from existing rows.
-- `-> 'code' IS NOT NULL` is used instead of the `?` operator, which JDBC
-- drivers can mistake for a bind parameter. Safe to run more than once.
UPDATE audit_logs
SET "before" = "before" - 'code'
WHERE resource_type = 'INVITE'
  AND "before" -> 'code' IS NOT NULL;

UPDATE audit_logs
SET "after" = "after" - 'code'
WHERE resource_type = 'INVITE'
  AND "after" -> 'code' IS NOT NULL;
