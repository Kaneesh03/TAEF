ALTER TABLE transactions
  ADD COLUMN retry_count INT NOT NULL DEFAULT 0,
  ADD COLUMN next_retry_at TIMESTAMP;

CREATE INDEX idx_transactions_stuck_recovery
  ON transactions (current_state, updated_at, next_retry_at, retry_count);
