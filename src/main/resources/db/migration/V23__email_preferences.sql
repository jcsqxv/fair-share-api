-- FS-041: each person chooses which emails they get. Both are on by default; in-app notifications are unaffected.
ALTER TABLE users
    ADD COLUMN activity_emails BOOLEAN NOT NULL DEFAULT true,
    ADD COLUMN reminder_emails BOOLEAN NOT NULL DEFAULT true;

-- An email queued before its person turned that kind off is skipped when its turn comes, never sent
ALTER TABLE email_outbox
    DROP CONSTRAINT chk_email_outbox_status,
    ADD CONSTRAINT chk_email_outbox_status CHECK (status IN ('PENDING', 'SENT', 'FAILED', 'SKIPPED'));
