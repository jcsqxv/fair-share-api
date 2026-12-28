-- The daily job that removes old IP addresses from the audit log finds them here, a batch at a time,
-- instead of reading every entry. It holds only entries that still have an address, so it stays small.
CREATE INDEX idx_audit_logs_with_ip_address ON audit_logs ("timestamp") WHERE ip_address IS NOT NULL;
