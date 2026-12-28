-- FS-062: yearly audit_logs partitions are made ahead of time, so inserts never fail for lack of one.
-- AuditPartitionJob calls this at startup and monthly. There is no DEFAULT partition on purpose: once
-- it held rows for a year, that year's partition could not be created until they were moved.
CREATE FUNCTION ensure_audit_partitions(first_year INT, last_year INT) RETURNS INT
    LANGUAGE plpgsql AS
$$
DECLARE
    y       INT;
    created INT := 0;
BEGIN
    -- Two instances running this at once take turns
    PERFORM pg_advisory_xact_lock(hashtext('ensure_audit_partitions'));
    FOR y IN first_year..last_year
        LOOP
            IF to_regclass(format('audit_logs_%s', y)) IS NULL THEN
                EXECUTE format(
                        'CREATE TABLE %I PARTITION OF audit_logs FOR VALUES FROM (%L) TO (%L)',
                        format('audit_logs_%s', y),
                        make_timestamptz(y, 1, 1, 0, 0, 0, 'UTC'),
                        make_timestamptz(y + 1, 1, 1, 0, 0, 0, 'UTC')
                        );
                created := created + 1;
            END IF;
        END LOOP;
    RETURN created;
END;
$$;
