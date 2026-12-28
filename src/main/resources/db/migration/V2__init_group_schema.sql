CREATE TABLE groups
(
    id          UUID PRIMARY KEY NOT NULL,
    name        VARCHAR(80)      NOT NULL,
    description TEXT,
    currency    VARCHAR(3)       NOT NULL,
    status      VARCHAR(50)      NOT NULL DEFAULT 'ACTIVE',
    end_date    DATE,
    created_by  UUID             NOT NULL REFERENCES users (id),
    created_at  TIMESTAMPTZ      NOT NULL DEFAULT now(),
    updated_at  TIMESTAMPTZ      NOT NULL DEFAULT now()
);

CREATE TABLE group_members
(
    id        UUID PRIMARY KEY NOT NULL,
    group_id  UUID             NOT NULL REFERENCES groups (id) ON DELETE CASCADE,
    user_id   UUID             NOT NULL REFERENCES users (id) ON DELETE CASCADE,
    role      VARCHAR(50)      NOT NULL,
    status    VARCHAR(50)      NOT NULL,
    joined_at TIMESTAMPTZ      NOT NULL DEFAULT now(),
    left_at   TIMESTAMPTZ,
    UNIQUE (group_id, user_id)
);

CREATE TABLE group_invites
(
    id         UUID PRIMARY KEY NOT NULL,
    group_id   UUID             NOT NULL REFERENCES groups (id) ON DELETE CASCADE,
    duration   VARCHAR(20)      NOT NULL,
    code       VARCHAR(22)      NOT NULL UNIQUE,
    expires_at TIMESTAMPTZ      NOT NULL,
    use_count  INTEGER          NOT NULL DEFAULT 0,
    active     BOOLEAN          NOT NULL DEFAULT false,
    created_by UUID             NOT NULL REFERENCES users (id),
    created_at TIMESTAMPTZ      NOT NULL DEFAULT now(),
    updated_at TIMESTAMPTZ      NOT NULL DEFAULT now(),
    CONSTRAINT chk_group_invites_duration
        CHECK (duration IN ('SIX_HOURS', 'ONE_DAY', 'SEVEN_DAYS', 'THIRTY_DAYS')),
    CONSTRAINT chk_group_invites_use_count
        CHECK (use_count >= 0)
);

CREATE UNIQUE INDEX uq_group_invites_active_duration ON group_invites (group_id, duration) WHERE active = true;
CREATE INDEX idx_group_invites_group_id ON group_invites (group_id);
CREATE INDEX idx_group_invites_code_active ON group_invites (code) WHERE active = true;
CREATE INDEX idx_group_members_group_id_status ON group_members (group_id, status);
CREATE INDEX idx_group_members_user_id ON group_members (user_id);
