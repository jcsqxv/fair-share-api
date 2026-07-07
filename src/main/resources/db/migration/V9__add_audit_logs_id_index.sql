-- Create a standard B-Tree index on the id column to support lookups
-- This replaces the index dropped when the primary key constraint was removed
CREATE INDEX idx_audit_logs_id ON audit_logs (id);
