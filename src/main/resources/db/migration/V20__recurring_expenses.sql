-- Recurring expenses (FS-067): a template for an expense that repeats, such as rent, with the same
-- amount, payers and shares each time. A daily job creates each due expense from it. Amounts are in
-- minor units of the template's currency, converted into the group's when each expense is created.
CREATE TABLE recurring_expenses
(
    id                  UUID PRIMARY KEY NOT NULL,
    group_id            UUID             NOT NULL REFERENCES groups (id) ON DELETE CASCADE,
    created_by          UUID             NOT NULL REFERENCES users (id),
    title               VARCHAR(120)     NOT NULL,
    amount              BIGINT           NOT NULL,
    currency            VARCHAR(3)       NOT NULL,
    split_type          VARCHAR(50)      NOT NULL,
    each_paid_own_share BOOLEAN          NOT NULL DEFAULT false,
    category            VARCHAR(50),
    notes               TEXT,
    -- WEEKLY repeats on the start date's weekday; MONTHLY on day_of_month, which every month has
    frequency           VARCHAR(20)      NOT NULL,
    day_of_month        INTEGER,
    start_date          DATE             NOT NULL,
    end_date            DATE,
    -- The next expense to create; only an active template has one
    next_due_date       DATE,
    status              VARCHAR(20)      NOT NULL DEFAULT 'ACTIVE',
    -- Why the job paused it, when it could not create an expense; empty when a person paused it
    paused_reason       VARCHAR(500),
    created_at          TIMESTAMPTZ      NOT NULL DEFAULT now(),
    updated_at          TIMESTAMPTZ      NOT NULL DEFAULT now(),
    CONSTRAINT chk_recurring_expenses_amount_positive CHECK (amount > 0),
    CONSTRAINT chk_recurring_expenses_schedule CHECK (
        (frequency = 'MONTHLY' AND day_of_month IS NOT NULL AND day_of_month BETWEEN 1 AND 28)
            OR (frequency = 'WEEKLY' AND day_of_month IS NULL)
        ),
    CONSTRAINT chk_recurring_expenses_dates CHECK (end_date IS NULL OR end_date >= start_date),
    CONSTRAINT chk_recurring_expenses_status CHECK (status IN ('ACTIVE', 'PAUSED', 'ENDED')),
    CONSTRAINT chk_recurring_expenses_next_due CHECK ((status = 'ACTIVE') = (next_due_date IS NOT NULL)),
    CONSTRAINT chk_recurring_expenses_paused_reason CHECK (paused_reason IS NULL OR status = 'PAUSED')
);

CREATE INDEX idx_recurring_expenses_group_id ON recurring_expenses (group_id);
-- What the daily job reads: active templates that are due
CREATE INDEX idx_recurring_expenses_due ON recurring_expenses (next_due_date) WHERE status = 'ACTIVE';

-- Who pays, in order; an amount only when several people pay, as for an expense
CREATE TABLE recurring_expense_payers
(
    recurring_expense_id UUID    NOT NULL REFERENCES recurring_expenses (id) ON DELETE CASCADE,
    position             INTEGER NOT NULL,
    user_id              UUID    NOT NULL REFERENCES users (id),
    amount               BIGINT,
    PRIMARY KEY (recurring_expense_id, position),
    CONSTRAINT uq_recurring_expense_payers_user UNIQUE (recurring_expense_id, user_id),
    CONSTRAINT chk_recurring_expense_payers_amount_positive CHECK (amount IS NULL OR amount > 0)
);

-- Who shares it, in order (an equal split gives any remainder to the first); an amount for exact splits
CREATE TABLE recurring_expense_splits
(
    recurring_expense_id UUID    NOT NULL REFERENCES recurring_expenses (id) ON DELETE CASCADE,
    position             INTEGER NOT NULL,
    user_id              UUID    NOT NULL REFERENCES users (id),
    amount               BIGINT,
    PRIMARY KEY (recurring_expense_id, position),
    CONSTRAINT uq_recurring_expense_splits_user UNIQUE (recurring_expense_id, user_id),
    CONSTRAINT chk_recurring_expense_splits_amount_positive CHECK (amount IS NULL OR amount > 0)
);
