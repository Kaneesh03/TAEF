-- V6: Adaptive Evidence Source Reliability Learning
-- Adds reliability_learned flag to transactions to ensure learning runs at most once per terminal outcome

ALTER TABLE transactions
  ADD COLUMN IF NOT EXISTS reliability_learned BOOLEAN NOT NULL DEFAULT false;

