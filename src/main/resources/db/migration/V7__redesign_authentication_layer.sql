-- ============================================================
-- V7: Redesign Authentication Layer
--
-- Migrates from self-managed auth (passwords, refresh tokens,
-- OAuth accounts) to external IdP (Keycloak) with JIT
-- provisioning via external_identities.
-- ============================================================

-- 1. Drop refresh_tokens table (now managed by Keycloak)
DROP TABLE IF EXISTS refresh_tokens;

-- 2. Drop password_hash from users (authentication is external)
ALTER TABLE users
    DROP COLUMN IF EXISTS password_hash;

-- 3. Add profile sync tracking column
ALTER TABLE users
    ADD COLUMN IF NOT EXISTS profile_last_updated_by VARCHAR(50);

-- 4. Drop old oauth_accounts table
DROP TABLE IF EXISTS oauth_accounts;

-- 5. Create external_identities table
CREATE TABLE IF NOT EXISTS external_identities
(
    id               UUID PRIMARY KEY NOT NULL,
    user_id          UUID             NOT NULL REFERENCES users (id) ON DELETE CASCADE,
    provider_name    VARCHAR(50)      NOT NULL,
    external_subject VARCHAR(255)     NOT NULL,
    linked_at        TIMESTAMPTZ      NOT NULL DEFAULT now(),
    UNIQUE (provider_name, external_subject)
);

CREATE INDEX idx_external_identities_user_id ON external_identities (user_id);
