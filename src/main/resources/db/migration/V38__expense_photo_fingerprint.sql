-- The SHA-256 of each photo's file as it was uploaded, so the same file can't be on an expense twice.
-- Empty for photos added before this; the constraint allows any number of those.
ALTER TABLE expense_photos
    ADD COLUMN sha256 VARCHAR(64),
    ADD CONSTRAINT uq_expense_photos_expense_sha256 UNIQUE (expense_id, sha256);
