-- An expense response names the person who added it, where it used to send only their id. The responses kept
-- for retries of a create still have the id, which can no longer be read, so give them the person too. The
-- caller of a create is always the expense's creator. The avatar is left out: a retry fills it in again.
UPDATE idempotency_keys k
SET response = jsonb_set(
        k.response,
        '{createdBy}',
        jsonb_build_object('id', u.id, 'displayName', u.display_name, 'avatarUrl', NULL)
    )
FROM users u
WHERE u.id = k.user_id
  AND k.scope = 'EXPENSE_CREATE'
  AND jsonb_typeof(k.response -> 'createdBy') = 'string';
