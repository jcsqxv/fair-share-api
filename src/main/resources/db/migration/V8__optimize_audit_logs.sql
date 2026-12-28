-- 1. Remove the unnecessary primary key from the append-only audit_logs table
-- This removes the B-Tree index overhead and satisfies the optimized JPA mapping
ALTER TABLE audit_logs
    DROP CONSTRAINT audit_logs_pkey;

-- 2. Pre-create partitions for the next several years to provide operational runway
CREATE TABLE audit_logs_2027 PARTITION OF audit_logs
    FOR VALUES FROM ('2027-01-01 00:00:00+00') TO ('2028-01-01 00:00:00+00');

CREATE TABLE audit_logs_2028 PARTITION OF audit_logs
    FOR VALUES FROM ('2028-01-01 00:00:00+00') TO ('2029-01-01 00:00:00+00');

CREATE TABLE audit_logs_2029 PARTITION OF audit_logs
    FOR VALUES FROM ('2029-01-01 00:00:00+00') TO ('2030-01-01 00:00:00+00');

CREATE TABLE audit_logs_2030 PARTITION OF audit_logs
    FOR VALUES FROM ('2030-01-01 00:00:00+00') TO ('2031-01-01 00:00:00+00');
