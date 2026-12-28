-- FS-055: a deleted account stays as an anonymised row, so the group's money history keeps its people
ALTER TABLE users
    ADD COLUMN deleted_at TIMESTAMPTZ;

-- Logins whose account was deleted, kept only as SHA-256("<provider>:<subject>"), so tokens issued before
-- the deletion are refused while a later sign-in with the same login starts a fresh account
CREATE TABLE deleted_identities
(
    subject_hash VARCHAR(64) PRIMARY KEY NOT NULL,
    deleted_at   TIMESTAMPTZ             NOT NULL
);
