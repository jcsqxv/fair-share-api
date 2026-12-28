-- FS-049: when each member was last reminded of their balance in the group, so the weekly reminder
-- reaches each person at most once in 7 days
ALTER TABLE group_members
    ADD COLUMN last_balance_reminder_at TIMESTAMPTZ;
