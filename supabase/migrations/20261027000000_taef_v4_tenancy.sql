-- V4: Multi-Tenant Applications, API Keys, and Dynamic Participant Configurations

CREATE TABLE IF NOT EXISTS apps (
  app_id      VARCHAR(50)  PRIMARY KEY,
  name        VARCHAR(100) NOT NULL,
  owner_email VARCHAR(255) NOT NULL,
  created_at  TIMESTAMP    NOT NULL DEFAULT now()
);

CREATE TABLE IF NOT EXISTS api_keys (
  key_id     BIGSERIAL   PRIMARY KEY,
  app_id     VARCHAR(50) NOT NULL REFERENCES apps(app_id) ON DELETE CASCADE,
  key_hash   VARCHAR(64) NOT NULL UNIQUE,
  key_prefix VARCHAR(16) NOT NULL,
  status     VARCHAR(20) NOT NULL DEFAULT 'ACTIVE',
  created_at TIMESTAMP   NOT NULL DEFAULT now(),
  expires_at TIMESTAMP
);

CREATE TABLE IF NOT EXISTS participant_configs (
  config_id            BIGSERIAL        PRIMARY KEY,
  app_id               VARCHAR(50)      NOT NULL REFERENCES apps(app_id) ON DELETE CASCADE,
  participant_id       VARCHAR(50)      NOT NULL,
  base_url             VARCHAR(255)     NOT NULL,
  status_query_path    VARCHAR(255)     NOT NULL,
  recovery_action_path VARCHAR(255),
  supported_actions    VARCHAR(255)     NOT NULL DEFAULT 'CONFIRM,CANCEL',
  initial_reliability  DOUBLE PRECISION NOT NULL DEFAULT 0.8,
  timeout_ms           INT              NOT NULL DEFAULT 3000,
  created_at           TIMESTAMP        NOT NULL DEFAULT now(),
  CONSTRAINT uq_app_participant UNIQUE (app_id, participant_id)
);

-- Backward-compatible tenancy column on transactions
ALTER TABLE transactions
  ADD COLUMN IF NOT EXISTS app_id VARCHAR(50) REFERENCES apps(app_id);

-- Seed default tenant for existing transactions and test fixtures
INSERT INTO apps (app_id, name, owner_email)
VALUES ('default_app', 'Default Reference Tenant', 'admin@taef.local')
ON CONFLICT (app_id) DO NOTHING;

-- Backfill existing rows without an assigned tenant
UPDATE transactions
SET app_id = 'default_app'
WHERE app_id IS NULL;

-- Performance and lookup indexes
CREATE INDEX IF NOT EXISTS idx_transactions_app_id ON transactions(app_id);
CREATE INDEX IF NOT EXISTS idx_api_keys_hash ON api_keys(key_hash);
CREATE INDEX IF NOT EXISTS idx_api_keys_app_id ON api_keys(app_id);
CREATE INDEX IF NOT EXISTS idx_participant_configs_app_id ON participant_configs(app_id);

