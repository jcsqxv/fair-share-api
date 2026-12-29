-- What members say about an expense or a payment. A comment is never part of the money: nothing here is read for a
-- balance. A deleted one stays as a trace without its text. deletion: who deleted it, its author or an admin.
CREATE TABLE comments
(
    id            UUID PRIMARY KEY NOT NULL,
    expense_id    UUID REFERENCES expenses (id) ON DELETE CASCADE,
    settlement_id UUID REFERENCES settlements (id) ON DELETE CASCADE,
    author_id     UUID             NOT NULL REFERENCES users (id),
    text          VARCHAR(500),
    created_at    TIMESTAMPTZ      NOT NULL,
    deletion      VARCHAR(20),
    CONSTRAINT chk_comments_on_one_thing CHECK (num_nonnulls(expense_id, settlement_id) = 1),
    CONSTRAINT chk_comments_deletion CHECK (deletion IN ('BY_AUTHOR', 'BY_ADMIN')),
    CONSTRAINT chk_comments_deleted_text CHECK ((text IS NULL) = (deletion IS NOT NULL))
);

-- For the lists, newest first
CREATE INDEX idx_comments_expense ON comments (expense_id, created_at DESC, id DESC) WHERE expense_id IS NOT NULL;
CREATE INDEX idx_comments_settlement ON comments (settlement_id, created_at DESC, id DESC) WHERE settlement_id IS NOT NULL;
-- For the counts, which leave out deleted ones
CREATE INDEX idx_comments_expense_count ON comments (expense_id) WHERE expense_id IS NOT NULL AND deletion IS NULL;
CREATE INDEX idx_comments_settlement_count ON comments (settlement_id) WHERE settlement_id IS NOT NULL AND deletion IS NULL;
-- For deleting an account
CREATE INDEX idx_comments_author ON comments (author_id) WHERE deletion IS NULL;

-- A notification about comments can name two people
ALTER TABLE notifications
    ADD COLUMN other_actor_id UUID REFERENCES users (id) ON DELETE SET NULL;

-- One unread notification per person and expense or payment gathers the comments. A read one stays as it is.
CREATE UNIQUE INDEX uq_notifications_unread_comments ON notifications (user_id, resource_type, resource_id)
    WHERE type = 'COMMENT_ADDED' AND NOT read;

-- The comments each notification gathered, so that it can be written again without a deleted one
CREATE TABLE comment_notifications
(
    notification_id UUID NOT NULL REFERENCES notifications (id) ON DELETE CASCADE,
    comment_id      UUID NOT NULL REFERENCES comments (id) ON DELETE CASCADE,
    PRIMARY KEY (notification_id, comment_id)
);

CREATE INDEX idx_comment_notifications_comment ON comment_notifications (comment_id);
