-- OAuthAccount: one provider account per user per provider
ALTER TABLE oauth_accounts
    ADD CONSTRAINT uq_oauth_accounts_provider_user
        UNIQUE (provider, provider_user_id);

-- GroupMember: a user can only be a member of a group once
ALTER TABLE group_members
    ADD CONSTRAINT uq_group_members_group_user
        UNIQUE (group_id, user_id);

-- Group: invite code must be globally unique
ALTER TABLE groups
    ADD CONSTRAINT uq_groups_invite_code
        UNIQUE (invite_code);

-- Group: invite link token must be globally unique
ALTER TABLE groups
    ADD CONSTRAINT uq_groups_invite_link_token
        UNIQUE (invite_link_token);

-- User: email must be globally unique
ALTER TABLE users
    ADD CONSTRAINT uq_users_email
        UNIQUE (email);
