-- A settlement leaves PENDING once, by being confirmed, disputed or cancelled (FS-034 to FS-036), and
-- records when. Rows resolved before this rule existed take their creation time.
UPDATE settlements
SET resolved_at = created_at
WHERE status <> 'PENDING'
  AND resolved_at IS NULL;

ALTER TABLE settlements
    ADD CONSTRAINT chk_settlements_resolved CHECK ((status = 'PENDING') = (resolved_at IS NULL));

-- The recipient must say why they dispute a settlement, and only a disputed one carries a reason.
ALTER TABLE settlements
    ADD CONSTRAINT chk_settlements_dispute_reason CHECK (
        (status = 'DISPUTED' AND dispute_reason IS NOT NULL AND btrim(dispute_reason) <> '')
            OR (status <> 'DISPUTED' AND dispute_reason IS NULL)
        );
