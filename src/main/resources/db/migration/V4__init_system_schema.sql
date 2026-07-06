-- 1. Create the partitioned parent table
CREATE TABLE audit_logs
(
    id            UUID             NOT NULL,
    timestamp     TIMESTAMPTZ      NOT NULL DEFAULT now(),
    actor_id      UUID             NOT NULL,
    group_id      UUID,
    action        VARCHAR(255)     NOT NULL,
    resource_type VARCHAR(255)     NOT NULL,
    resource_id   UUID             NOT NULL,
    before        JSONB,
    after         JSONB,
    ip_address    VARCHAR(255),
    PRIMARY KEY (id, timestamp)
) PARTITION BY RANGE (timestamp);

CREATE TABLE notifications
(
    id            UUID PRIMARY KEY NOT NULL,
    user_id       UUID             NOT NULL REFERENCES users (id) ON DELETE CASCADE,
    group_id      UUID                      REFERENCES groups (id) ON DELETE CASCADE,
    type          VARCHAR(100)     NOT NULL,
    title         VARCHAR(255)     NOT NULL,
    body          VARCHAR(500),
    resource_type VARCHAR(50),
    resource_id   UUID,
    read          BOOLEAN          NOT NULL DEFAULT false,
    created_at    TIMESTAMPTZ      NOT NULL DEFAULT now(),
    read_at       TIMESTAMPTZ
);

CREATE TABLE shedlock
(
    name       VARCHAR(64) PRIMARY KEY NOT NULL,
    lock_until TIMESTAMPTZ             NOT NULL,
    locked_at  TIMESTAMPTZ             NOT NULL,
    locked_by  VARCHAR(255)            NOT NULL
);

-- 2. Create the first partition
CREATE TABLE audit_logs_2026 PARTITION OF audit_logs
    FOR VALUES FROM ('2026-01-01 00:00:00+00') TO ('2027-01-01 00:00:00+00');

-- 3. Apply indexes (Consolidated)
CREATE INDEX idx_audit_logs_group_id_timestamp ON audit_logs (group_id, timestamp DESC);
CREATE INDEX idx_audit_logs_actor_id ON audit_logs (actor_id);
CREATE INDEX idx_audit_logs_resource ON audit_logs (resource_type, resource_id);
CREATE INDEX idx_audit_logs_before_gin ON audit_logs USING GIN (before);
CREATE INDEX idx_audit_logs_after_gin ON audit_logs USING GIN (after);

CREATE INDEX idx_notifications_user_id_read ON notifications (user_id, read);
CREATE INDEX idx_notifications_user_id_created_at ON notifications (user_id, created_at DESC);
