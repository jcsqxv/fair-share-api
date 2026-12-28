-- FS-053: groups can ask an admin to approve each newcomer; off by default, so links join at once
ALTER TABLE groups
    ADD COLUMN join_approval_required BOOLEAN NOT NULL DEFAULT false;

-- A request to join, from an invite link, kept after it is decided as a record of who let whom in
CREATE TABLE group_join_requests
(
    id         UUID PRIMARY KEY NOT NULL,
    group_id   UUID             NOT NULL REFERENCES groups (id) ON DELETE CASCADE,
    user_id    UUID             NOT NULL REFERENCES users (id) ON DELETE CASCADE,
    invite_id  UUID REFERENCES group_invites (id) ON DELETE SET NULL,
    status     VARCHAR(20)      NOT NULL DEFAULT 'PENDING',
    created_at TIMESTAMPTZ      NOT NULL DEFAULT now(),
    decided_at TIMESTAMPTZ,
    decided_by UUID REFERENCES users (id) ON DELETE SET NULL,
    CONSTRAINT chk_join_requests_status CHECK (status IN ('PENDING', 'APPROVED', 'REJECTED')),
    CONSTRAINT chk_join_requests_decided CHECK ((status = 'PENDING') = (decided_at IS NULL)),
    CONSTRAINT chk_join_requests_dates CHECK (decided_at IS NULL OR decided_at >= created_at)
);

-- One pending request per person and group
CREATE UNIQUE INDEX uq_join_requests_pending ON group_join_requests (group_id, user_id) WHERE status = 'PENDING';
CREATE INDEX idx_join_requests_group_status ON group_join_requests (group_id, status, created_at DESC);
CREATE INDEX idx_join_requests_user_id ON group_join_requests (user_id);
