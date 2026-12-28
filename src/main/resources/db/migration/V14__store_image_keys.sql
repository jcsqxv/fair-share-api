-- Store storage keys for uploaded images, never links a client chose (FS-057). Links are presigned
-- for each response, so they never expire in the database. Existing values were links set by
-- clients or copied from the sign-in provider, not keys, so they are dropped.

-- 1. Avatars: our upload's key, and separately the sign-in provider's picture (filled at next sign-in)
ALTER TABLE users
    RENAME COLUMN avatar_url TO avatar_key;
UPDATE users
SET avatar_key = NULL;
ALTER TABLE users
    ADD COLUMN provider_avatar_url VARCHAR(512);

-- 2. Receipts: the uploaded image's key
ALTER TABLE expenses
    RENAME COLUMN receipt_url TO receipt_key;
UPDATE expenses
SET receipt_key = NULL;
