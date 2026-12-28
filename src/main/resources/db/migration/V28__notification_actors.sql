-- The person a notification or queued email names. Its text holds a placeholder for them, filled in with
-- their current name when it is shown or sent, so a renamed or deleted person is never shown by an old name.
-- Rows from before have no actor and keep their text as written.
ALTER TABLE notifications
    ADD COLUMN actor_id UUID REFERENCES users (id) ON DELETE SET NULL;

ALTER TABLE email_outbox
    ADD COLUMN actor_id UUID REFERENCES users (id) ON DELETE SET NULL;
