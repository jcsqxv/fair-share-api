-- Rate limit counts shared between instances, used with RATE_LIMIT_STORE=postgres: one row per bucket,
-- its state as Bucket4j writes it, and when (epoch milliseconds) it is full again and may be removed
CREATE TABLE rate_limit_buckets
(
    id         VARCHAR(255) PRIMARY KEY NOT NULL,
    state      BYTEA,
    expires_at BIGINT
);

CREATE INDEX idx_rate_limit_buckets_expires_at ON rate_limit_buckets (expires_at);
