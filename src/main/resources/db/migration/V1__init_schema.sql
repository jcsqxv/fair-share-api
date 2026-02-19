CREATE TABLE audit_logs
(
    id            UUID         NOT NULL,
    timestamp     TIMESTAMPTZ  NOT NULL DEFAULT now(),
    actor_id      UUID         NOT NULL,
    group_id      UUID,
    action        VARCHAR(255) NOT NULL,
    resource_type VARCHAR(255) NOT NULL,
    resource_id   UUID         NOT NULL,
    before        JSONB,
    after         JSONB,
    ip_address    VARCHAR(255),
    CONSTRAINT pk_audit_logs PRIMARY KEY (id)
);

CREATE TABLE users
(
    id               UUID         NOT NULL,
    email            VARCHAR(255) NOT NULL,
    password_hash    VARCHAR(255),
    display_name     VARCHAR(60)  NOT NULL,
    avatar_url       VARCHAR(255),
    default_currency VARCHAR(3)   NOT NULL DEFAULT 'USD',
    created_at       TIMESTAMPTZ  NOT NULL DEFAULT now(),
    CONSTRAINT pk_users PRIMARY KEY (id)
);

CREATE TABLE oauth_accounts
(
    id               UUID         NOT NULL,
    user_id          UUID         NOT NULL,
    provider         VARCHAR(50)  NOT NULL,
    provider_user_id VARCHAR(255) NOT NULL,
    email            VARCHAR(255),
    linked_at        TIMESTAMPTZ  NOT NULL DEFAULT now(),
    CONSTRAINT pk_oauth_accounts PRIMARY KEY (id)
);

CREATE TABLE groups
(
    id                UUID         NOT NULL,
    name              VARCHAR(80)  NOT NULL,
    description       VARCHAR(300),
    currency          VARCHAR(3)   NOT NULL,
    status            VARCHAR(50)  NOT NULL DEFAULT 'ACTIVE',
    end_date          DATE,
    invite_code       VARCHAR(6)   NOT NULL,
    invite_link_token VARCHAR(255) NOT NULL,
    created_by        UUID         NOT NULL,
    created_at        TIMESTAMPTZ  NOT NULL DEFAULT now(),
    updated_at        TIMESTAMPTZ  NOT NULL DEFAULT now(),
    CONSTRAINT pk_groups PRIMARY KEY (id)
);

CREATE TABLE group_members
(
    id         UUID        NOT NULL,
    group_id   UUID        NOT NULL,
    user_id    UUID        NOT NULL,
    role       VARCHAR(50) NOT NULL,
    status     VARCHAR(50) NOT NULL,
    nickname   VARCHAR(40),
    joined_at  TIMESTAMPTZ,
    left_at    TIMESTAMPTZ,
    invited_by UUID,
    CONSTRAINT pk_group_members PRIMARY KEY (id)
);

CREATE TABLE invitations
(
    id            UUID         NOT NULL,
    group_id      UUID         NOT NULL,
    invited_by    UUID         NOT NULL,
    invited_email VARCHAR(255) NOT NULL,
    token         VARCHAR(255) NOT NULL,
    expires_at    TIMESTAMPTZ  NOT NULL,
    status        VARCHAR(50)  NOT NULL DEFAULT 'PENDING',
    created_at    TIMESTAMPTZ  NOT NULL DEFAULT now(),
    CONSTRAINT pk_invitations PRIMARY KEY (id)
);

CREATE TABLE expenses
(
    id           UUID           NOT NULL,
    group_id     UUID           NOT NULL,
    payer_id     UUID           NOT NULL,
    title        VARCHAR(120)   NOT NULL,
    amount       DECIMAL(12, 2) NOT NULL,
    split_type   VARCHAR(50)    NOT NULL,
    category     VARCHAR(50),
    expense_date DATE           NOT NULL,
    notes        VARCHAR(500),
    receipt_url  VARCHAR(255),
    created_by   UUID           NOT NULL,
    created_at   TIMESTAMPTZ    NOT NULL DEFAULT now(),
    updated_at   TIMESTAMPTZ    NOT NULL DEFAULT now(),
    deleted_at   TIMESTAMPTZ,
    CONSTRAINT pk_expenses PRIMARY KEY (id)
);

CREATE TABLE expense_splits
(
    id         UUID           NOT NULL,
    expense_id UUID           NOT NULL,
    user_id    UUID           NOT NULL,
    amount     DECIMAL(12, 2) NOT NULL,
    CONSTRAINT pk_expense_splits PRIMARY KEY (id)
);

CREATE TABLE settlements
(
    id              UUID           NOT NULL,
    group_id        UUID           NOT NULL,
    payer_id        UUID           NOT NULL,
    recipient_id    UUID           NOT NULL,
    amount          DECIMAL(12, 2) NOT NULL,
    status          VARCHAR(50)    NOT NULL DEFAULT 'PENDING',
    proof_type      VARCHAR(50)    NOT NULL,
    proof_image_url VARCHAR(255),
    proof_reference VARCHAR(200),
    note            VARCHAR(300),
    dispute_reason  VARCHAR(500),
    settled_at      DATE           NOT NULL DEFAULT CURRENT_DATE,
    created_at      TIMESTAMPTZ    NOT NULL DEFAULT now(),
    resolved_at     TIMESTAMPTZ,
    CONSTRAINT pk_settlements PRIMARY KEY (id)
);

CREATE TABLE notifications
(
    id            UUID         NOT NULL,
    user_id       UUID         NOT NULL,
    group_id      UUID,
    type          VARCHAR(100) NOT NULL,
    title         VARCHAR(255) NOT NULL,
    body          VARCHAR(500),
    resource_type VARCHAR(50),
    resource_id   UUID,
    read          BOOLEAN      NOT NULL DEFAULT false,
    created_at    TIMESTAMPTZ  NOT NULL DEFAULT now(),
    read_at       TIMESTAMPTZ,
    CONSTRAINT pk_notifications PRIMARY KEY (id)
);

-- Foreign Keys
ALTER TABLE audit_logs
    ADD CONSTRAINT fk_audit_logs_on_actor FOREIGN KEY (actor_id) REFERENCES users (id);

ALTER TABLE audit_logs
    ADD CONSTRAINT fk_audit_logs_on_group FOREIGN KEY (group_id) REFERENCES groups (id);

ALTER TABLE oauth_accounts
    ADD CONSTRAINT fk_oauth_accounts_on_user FOREIGN KEY (user_id) REFERENCES users (id);

ALTER TABLE groups
    ADD CONSTRAINT fk_groups_on_created_by FOREIGN KEY (created_by) REFERENCES users (id);

ALTER TABLE group_members
    ADD CONSTRAINT fk_group_members_on_group FOREIGN KEY (group_id) REFERENCES groups (id);

ALTER TABLE group_members
    ADD CONSTRAINT fk_group_members_on_user FOREIGN KEY (user_id) REFERENCES users (id);

ALTER TABLE group_members
    ADD CONSTRAINT fk_group_members_on_invited_by FOREIGN KEY (invited_by) REFERENCES users (id);

ALTER TABLE invitations
    ADD CONSTRAINT fk_invitations_on_group FOREIGN KEY (group_id) REFERENCES groups (id);

ALTER TABLE invitations
    ADD CONSTRAINT fk_invitations_on_invited_by FOREIGN KEY (invited_by) REFERENCES users (id);

ALTER TABLE expenses
    ADD CONSTRAINT fk_expenses_on_group FOREIGN KEY (group_id) REFERENCES groups (id);

ALTER TABLE expenses
    ADD CONSTRAINT fk_expenses_on_payer FOREIGN KEY (payer_id) REFERENCES users (id);

ALTER TABLE expenses
    ADD CONSTRAINT fk_expenses_on_created_by FOREIGN KEY (created_by) REFERENCES users (id);

ALTER TABLE expense_splits
    ADD CONSTRAINT fk_expense_splits_on_expense FOREIGN KEY (expense_id) REFERENCES expenses (id);

ALTER TABLE expense_splits
    ADD CONSTRAINT fk_expense_splits_on_user FOREIGN KEY (user_id) REFERENCES users (id);

ALTER TABLE settlements
    ADD CONSTRAINT fk_settlements_on_group FOREIGN KEY (group_id) REFERENCES groups (id);

ALTER TABLE settlements
    ADD CONSTRAINT fk_settlements_on_payer FOREIGN KEY (payer_id) REFERENCES users (id);

ALTER TABLE settlements
    ADD CONSTRAINT fk_settlements_on_recipient FOREIGN KEY (recipient_id) REFERENCES users (id);

ALTER TABLE notifications
    ADD CONSTRAINT fk_notifications_on_user FOREIGN KEY (user_id) REFERENCES users (id);

ALTER TABLE notifications
    ADD CONSTRAINT fk_notifications_on_group FOREIGN KEY (group_id) REFERENCES groups (id);
