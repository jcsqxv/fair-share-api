-- FS-039: emails to send, written in the transaction of the change they report, so a change that rolls
-- back sends nothing and one that commits is sent even if the app stops straight after. A job sends
-- pending rows, retrying with a growing wait, and records the outcome.
CREATE TABLE email_outbox
(
    id                UUID PRIMARY KEY NOT NULL,
    user_id           UUID             NOT NULL REFERENCES users (id) ON DELETE CASCADE,
    notification_type VARCHAR(100)     NOT NULL,
    subject           VARCHAR(255)     NOT NULL,
    body              TEXT             NOT NULL,
    group_id          UUID,
    resource_type     VARCHAR(50),
    resource_id       UUID,
    status            VARCHAR(20)      NOT NULL DEFAULT 'PENDING',
    attempts          INTEGER          NOT NULL DEFAULT 0,
    next_attempt_at   TIMESTAMPTZ      NOT NULL DEFAULT now(),
    last_error        VARCHAR(500),
    created_at        TIMESTAMPTZ      NOT NULL DEFAULT now(),
    sent_at           TIMESTAMPTZ,
    CONSTRAINT chk_email_outbox_status CHECK (status IN ('PENDING', 'SENT', 'FAILED')),
    CONSTRAINT chk_email_outbox_sent CHECK ((status = 'SENT') = (sent_at IS NOT NULL)),
    CONSTRAINT chk_email_outbox_attempts CHECK (attempts >= 0)
);

CREATE INDEX idx_email_outbox_due ON email_outbox (next_attempt_at) WHERE status = 'PENDING';
CREATE INDEX idx_email_outbox_user_id ON email_outbox (user_id);
