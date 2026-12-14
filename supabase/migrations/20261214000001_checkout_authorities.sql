-- Snapshot required checkout sources. Historic tenant transactions without bindings
-- must be reviewed before automatic verification. No payment status is inferred.
ALTER TABLE transactions
    ADD COLUMN IF NOT EXISTS payment_source VARCHAR(100),
    ADD COLUMN IF NOT EXISTS inventory_source VARCHAR(100),
    ADD COLUMN IF NOT EXISTS order_source VARCHAR(100),
    ADD COLUMN IF NOT EXISTS evidence_batch UUID;
ALTER TABLE evidence ADD COLUMN IF NOT EXISTS evidence_batch UUID;
