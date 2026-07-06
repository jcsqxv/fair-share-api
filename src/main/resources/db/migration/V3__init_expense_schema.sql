CREATE TABLE expenses
(
    id           UUID PRIMARY KEY NOT NULL,
    group_id     UUID             NOT NULL REFERENCES groups (id),
    payer_id     UUID             NOT NULL REFERENCES users (id),
    title        VARCHAR(120)     NOT NULL,
    amount       DECIMAL(12, 2)   NOT NULL,
    split_type   VARCHAR(50)      NOT NULL,
    category     VARCHAR(50),
    expense_date DATE             NOT NULL DEFAULT CURRENT_DATE,
    notes        TEXT,
    receipt_url  VARCHAR(255),
    created_by   UUID             NOT NULL REFERENCES users (id),
    created_at   TIMESTAMPTZ      NOT NULL DEFAULT now(),
    updated_at   TIMESTAMPTZ      NOT NULL DEFAULT now(),
    deleted_at   TIMESTAMPTZ
);

CREATE TABLE expense_splits
(
    id         UUID PRIMARY KEY NOT NULL,
    expense_id UUID             NOT NULL REFERENCES expenses (id) ON DELETE CASCADE,
    user_id    UUID             NOT NULL REFERENCES users (id),
    amount     DECIMAL(12, 2)   NOT NULL
);

CREATE TABLE settlements
(
    id              UUID PRIMARY KEY NOT NULL,
    group_id        UUID             NOT NULL REFERENCES groups (id),
    payer_id        UUID             NOT NULL REFERENCES users (id),
    recipient_id    UUID             NOT NULL REFERENCES users (id),
    amount          DECIMAL(12, 2)   NOT NULL,
    status          VARCHAR(50)      NOT NULL DEFAULT 'PENDING',
    proof_type      VARCHAR(50)      NOT NULL,
    proof_image_url VARCHAR(255),
    proof_reference VARCHAR(200),
    note            TEXT,
    dispute_reason  VARCHAR(500),
    settled_at      DATE             NOT NULL DEFAULT CURRENT_DATE,
    created_at      TIMESTAMPTZ      NOT NULL DEFAULT now(),
    resolved_at     TIMESTAMPTZ
);

CREATE INDEX idx_expenses_group_id ON expenses (group_id) WHERE deleted_at IS NULL;
CREATE INDEX idx_expenses_payer_id ON expenses (payer_id);
CREATE INDEX idx_expenses_expense_date ON expenses (expense_date);
CREATE INDEX idx_expense_splits_expense_id ON expense_splits (expense_id);
CREATE INDEX idx_expense_splits_user_id ON expense_splits (user_id);
CREATE UNIQUE INDEX uq_settlement_pending ON settlements (group_id, payer_id, recipient_id) WHERE status = 'PENDING';
CREATE INDEX idx_settlements_group_id ON settlements (group_id);
CREATE INDEX idx_settlements_payer_id ON settlements (payer_id);
CREATE INDEX idx_settlements_recipient_id ON settlements (recipient_id);
CREATE INDEX idx_settlements_status ON settlements (status);
