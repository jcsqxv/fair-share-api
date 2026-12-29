-- A disputed payment goes on with new proof instead of being recorded again, and a dispute is closed once it no
-- longer matters.
-- proof_sent_at: when the latest proof was sent; empty while that is the first one, sent when the payment was recorded.
-- disputed_at: when the latest reason was given, for a payment confirmed or cancelled after that dispute. While it is
-- disputed that is resolved_at, and after new proof the reason belongs to the earlier one.
-- closed_at: when a dispute was closed. Nothing more can be done with it.
ALTER TABLE settlements
    ADD COLUMN proof_sent_at TIMESTAMPTZ,
    ADD COLUMN disputed_at   TIMESTAMPTZ,
    ADD COLUMN closed_at     TIMESTAMPTZ,
    ADD CONSTRAINT chk_settlements_closed CHECK (closed_at IS NULL OR status = 'DISPUTED');

-- The latest reason stays on the payment, whatever happens next. A disputed one always has a reason.
ALTER TABLE settlements
    DROP CONSTRAINT chk_settlements_dispute_reason,
    ADD CONSTRAINT chk_settlements_dispute_reason CHECK (
        (status <> 'DISPUTED' OR dispute_reason IS NOT NULL) AND btrim(dispute_reason) <> ''
        );

-- Each proof that was disputed and followed by a new one. The latest is on the payment itself, so payments that
-- have only one need nothing here.
CREATE TABLE settlement_earlier_proofs
(
    id              UUID PRIMARY KEY NOT NULL,
    settlement_id   UUID             NOT NULL REFERENCES settlements (id) ON DELETE CASCADE,
    proof_type      VARCHAR(50)      NOT NULL,
    proof_key       VARCHAR(255),
    proof_reference VARCHAR(200),
    note            TEXT,
    settled_at      DATE             NOT NULL,
    sent_at         TIMESTAMPTZ      NOT NULL,
    dispute_reason  VARCHAR(500)     NOT NULL,
    disputed_at     TIMESTAMPTZ      NOT NULL,
    CONSTRAINT chk_settlement_earlier_proofs_proof CHECK (
        (proof_type = 'IMAGE' AND proof_key IS NOT NULL AND proof_reference IS NULL)
            OR (proof_type = 'TRANSACTION_REFERENCE' AND proof_reference IS NOT NULL AND proof_key IS NULL)
        )
);

CREATE INDEX idx_settlement_earlier_proofs_settlement_id ON settlement_earlier_proofs (settlement_id);

-- New proof used to be sent as another payment, so a dispute that was followed by one between the same two people is
-- closed, as of then. The others stay open. Reads the table once, however many payments two people have.
UPDATE settlements s
SET closed_at = followed.next_at
FROM (SELECT id, LEAD(created_at) OVER (PARTITION BY group_id, payer_id, recipient_id ORDER BY created_at, id) AS next_at
      FROM settlements) followed
WHERE followed.id = s.id
  AND followed.next_at IS NOT NULL
  AND s.status = 'DISPUTED';
