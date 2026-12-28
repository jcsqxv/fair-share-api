CREATE TABLE users
(
    id               UUID PRIMARY KEY NOT NULL,
    email            VARCHAR(255)     NOT NULL UNIQUE,
    password_hash    VARCHAR(255),
    display_name     VARCHAR(60)      NOT NULL,
    avatar_url       VARCHAR(255),
    default_currency VARCHAR(3)       NOT NULL DEFAULT 'USD',
    created_at       TIMESTAMPTZ      NOT NULL DEFAULT now()
);

CREATE TABLE oauth_accounts
(
    id               UUID PRIMARY KEY NOT NULL,
    user_id          UUID             NOT NULL REFERENCES users (id) ON DELETE CASCADE,
    provider         VARCHAR(50)      NOT NULL,
    provider_user_id VARCHAR(255)     NOT NULL,
    email            VARCHAR(255),
    linked_at        TIMESTAMPTZ      NOT NULL DEFAULT now(),
    UNIQUE (provider, provider_user_id)
);

CREATE TABLE refresh_tokens
(
    id         UUID PRIMARY KEY NOT NULL,
    user_id    UUID             NOT NULL REFERENCES users (id) ON DELETE CASCADE,
    jti        UUID             NOT NULL UNIQUE,
    token_hash VARCHAR(255)     NOT NULL,
    expires_at TIMESTAMPTZ      NOT NULL,
    revoked_at TIMESTAMPTZ,
    created_at TIMESTAMPTZ      NOT NULL DEFAULT now()
);

CREATE INDEX idx_refresh_tokens_user_id ON refresh_tokens (user_id);
CREATE INDEX idx_refresh_tokens_token_hash ON refresh_tokens (token_hash);
CREATE INDEX idx_refresh_tokens_jti ON refresh_tokens (jti);
