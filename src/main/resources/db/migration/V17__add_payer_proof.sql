-- Each payer may attach an optional proof of what they paid towards an expense (FS-068). Like the
-- receipt, the column holds the image's storage key; responses show a fresh presigned link instead.
ALTER TABLE expense_payers
    ADD COLUMN proof_key VARCHAR(255);
