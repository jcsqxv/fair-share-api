-- The photos on an expense, each with who added it and when. Like other images, photo_key is the image's
-- storage key; responses show a fresh presigned link instead.
CREATE TABLE expense_photos
(
    id         UUID PRIMARY KEY NOT NULL,
    expense_id UUID             NOT NULL REFERENCES expenses (id) ON DELETE CASCADE,
    photo_key  VARCHAR(255)     NOT NULL,
    added_by   UUID             NOT NULL REFERENCES users (id),
    added_at   TIMESTAMPTZ      NOT NULL DEFAULT now()
);

CREATE INDEX idx_expense_photos_expense_id ON expense_photos (expense_id);

-- An expense response lists its photos. The responses kept for retries of a create have no list, and can't be
-- read without one. A new expense never has photos, so it is empty.
UPDATE idempotency_keys
SET response = response || '{"photos": []}'
WHERE scope = 'EXPENSE_CREATE'
  AND jsonb_typeof(response) = 'object';
