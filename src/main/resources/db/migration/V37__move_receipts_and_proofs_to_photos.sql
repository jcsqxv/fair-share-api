-- Every receipt and payer proof becomes a photo on its expense, deleted expenses included; the files stay where they
-- are in storage. A receipt goes to whoever added the expense, and a proof to its payer. Neither had a date: the
-- activity log says when each was attached, or else the expense's own date is used.
INSERT INTO expense_photos (id, expense_id, photo_key, added_by, added_at)
SELECT gen_random_uuid(),
       e.id,
       e.receipt_key,
       e.created_by,
       COALESCE((SELECT MAX(a.timestamp)
                 FROM audit_logs a
                 WHERE a.resource_type = 'EXPENSE'
                   AND a.resource_id = e.id
                   AND a.after ->> 'receiptKey' = e.receipt_key), e.created_at)
FROM expenses e
WHERE e.receipt_key IS NOT NULL;

INSERT INTO expense_photos (id, expense_id, photo_key, added_by, added_at)
SELECT gen_random_uuid(),
       e.id,
       p.proof_key,
       p.user_id,
       COALESCE((SELECT MAX(a.timestamp)
                 FROM audit_logs a
                 WHERE a.resource_type = 'EXPENSE'
                   AND a.resource_id = e.id
                   AND a.after ->> 'proofKey' = p.proof_key), e.created_at)
FROM expense_payers p
         JOIN expenses e ON e.id = p.expense_id
WHERE p.proof_key IS NOT NULL;

ALTER TABLE expenses
    DROP COLUMN receipt_key;

ALTER TABLE expense_payers
    DROP COLUMN proof_key;
