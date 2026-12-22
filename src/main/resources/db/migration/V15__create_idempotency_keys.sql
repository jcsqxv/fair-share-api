-- Idempotency keys (FS-058): a client's retry of a create returns the first result instead of saving again.
-- A key belongs to one user; the row is claimed in the same transaction as the create, so a failed create
-- leaves no key behind and a concurrent duplicate waits on the row until the first commits.
CREATE TABLE idempotency_keys
(
    user_id         UUID        NOT NULL REFERENCES users (id) ON DELETE CASCADE,
    idempotency_key UUID        NOT NULL,
    scope           VARCHAR(64) NOT NULL,
    request_hash    CHAR(64)    NOT NULL,
    response        JSONB,
    created_at      TIMESTAMPTZ NOT NULL DEFAULT now(),
    PRIMARY KEY (user_id, idempotency_key)
);

CREATE INDEX idx_idempotency_keys_created_at ON idempotency_keys (created_at);
