-- A person's phone number, as "+" and its digits. Nobody else sees it unless the person shows it in a group.
-- email_from_token_at: when the token that brought the current email was issued, so that a token from before a
-- change can't bring the old email back. Empty while the email never changed.
ALTER TABLE users
    ADD COLUMN phone_number        VARCHAR(16),
    ADD COLUMN email_from_token_at TIMESTAMPTZ,
    ADD CONSTRAINT chk_users_phone_number CHECK (phone_number ~ '^\+[1-9][0-9]{6,14}$');

-- Whether the member shows their phone number to this group. Only ever for an active member, so whatever ends a
-- membership has to hide it first.
ALTER TABLE group_members
    ADD COLUMN phone_number_shown BOOLEAN NOT NULL DEFAULT false,
    ADD CONSTRAINT chk_group_members_phone_number_shown CHECK (NOT phone_number_shown OR status = 'ACTIVE');

-- Where a person gets paid. changed_at: when it was added or last changed.
CREATE TABLE payment_details
(
    id           UUID PRIMARY KEY NOT NULL,
    user_id      UUID             NOT NULL REFERENCES users (id) ON DELETE CASCADE,
    kind         VARCHAR(20)      NOT NULL,
    service      VARCHAR(40)      NOT NULL,
    number       VARCHAR(34)      NOT NULL,
    account_name VARCHAR(80)      NOT NULL,
    changed_at   TIMESTAMPTZ      NOT NULL,
    CONSTRAINT chk_payment_details_kind CHECK (kind IN ('MOBILE_MONEY', 'BANK_ACCOUNT'))
);

CREATE INDEX idx_payment_details_user_id ON payment_details (user_id);

-- The address an email goes to, when that isn't the one its person has when it is sent
ALTER TABLE email_outbox
    ADD COLUMN recipient VARCHAR(255);
