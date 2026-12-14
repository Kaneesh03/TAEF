-- Transactional delivery queue. Only verified checkouts enter this queue.
CREATE TABLE IF NOT EXISTS recovery_jobs (
    transaction_id UUID PRIMARY KEY REFERENCES transactions ON DELETE CASCADE,
    decision VARCHAR(32) NOT NULL,
    confidence DOUBLE PRECISION NOT NULL,
    attempts INTEGER NOT NULL DEFAULT 0,
    due_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    claim_token UUID,
    finished_at TIMESTAMPTZ
);
CREATE INDEX IF NOT EXISTS idx_recovery_jobs_due ON recovery_jobs(due_at) WHERE finished_at IS NULL;

CREATE TABLE IF NOT EXISTS recovery_actions (
    transaction_id UUID NOT NULL REFERENCES recovery_jobs ON DELETE CASCADE,
    participant_id VARCHAR(50) NOT NULL,
    action VARCHAR(16) NOT NULL,
    idempotency_key TEXT NOT NULL UNIQUE,
    base_url TEXT NOT NULL,
    action_path TEXT NOT NULL,
    timeout_ms INTEGER NOT NULL,
    supported BOOLEAN NOT NULL,
    attempts INTEGER NOT NULL DEFAULT 0,
    last_http_status INTEGER,
    acknowledged_at TIMESTAMPTZ,
    PRIMARY KEY (transaction_id, participant_id)
);
ALTER TABLE recovery_jobs ENABLE ROW LEVEL SECURITY;
ALTER TABLE recovery_actions ENABLE ROW LEVEL SECURITY;
