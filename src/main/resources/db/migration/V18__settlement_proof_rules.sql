-- A settlement's photo is stored as a storage key and shown through a fresh presigned link, as receipts
-- and payer proofs are (FS-033), so the column is named for what it holds.
ALTER TABLE settlements
    RENAME COLUMN proof_image_url TO proof_key;

-- Proof is mandatory: a photo for IMAGE, a payment reference for TRANSACTION_REFERENCE, never both.
ALTER TABLE settlements
    ADD CONSTRAINT chk_settlements_proof CHECK (
        (proof_type = 'IMAGE' AND proof_key IS NOT NULL AND proof_reference IS NULL)
            OR (proof_type = 'TRANSACTION_REFERENCE' AND proof_reference IS NOT NULL AND proof_key IS NULL)
        );

-- One pending settlement at a time from one person to another in a group; the group's lock already
-- serialises settlements, so this only backs that rule up.
CREATE UNIQUE INDEX uq_settlements_pending_pair
    ON settlements (group_id, payer_id, recipient_id)
    WHERE status = 'PENDING';
