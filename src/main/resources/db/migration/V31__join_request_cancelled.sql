-- The person who asked can withdraw a request that is still pending: it is kept, as CANCELLED
ALTER TABLE group_join_requests
    DROP CONSTRAINT chk_join_requests_status,
    ADD CONSTRAINT chk_join_requests_status CHECK (status IN ('PENDING', 'APPROVED', 'REJECTED', 'CANCELLED'));
