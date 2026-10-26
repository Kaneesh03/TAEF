-- Supabase Migration: TAEF Schema and Seed Data
-- Project Ref: xdpwxbywobypaazjsxtf

-- 1. Core Transaction & Assurance Tables
CREATE TABLE IF NOT EXISTS transactions (
  transaction_id UUID PRIMARY KEY,
  order_id       VARCHAR(100) NOT NULL,
  current_state  VARCHAR(30)  NOT NULL,
  retry_count    INT          NOT NULL DEFAULT 0,
  next_retry_at  TIMESTAMP,
  created_at     TIMESTAMP    NOT NULL DEFAULT now(),
  updated_at     TIMESTAMP    NOT NULL DEFAULT now()
);

CREATE INDEX IF NOT EXISTS idx_transactions_stuck_recovery
  ON transactions (current_state, updated_at, next_retry_at, retry_count);

CREATE TABLE IF NOT EXISTS transaction_events (
  event_id       BIGSERIAL PRIMARY KEY,
  transaction_id UUID         NOT NULL REFERENCES transactions(transaction_id) ON DELETE CASCADE,
  from_state     VARCHAR(30),
  to_state       VARCHAR(30)  NOT NULL,
  reason         VARCHAR(255),
  occurred_at    TIMESTAMP    NOT NULL DEFAULT now()
);

CREATE TABLE IF NOT EXISTS evidence_sources (
  source_id        VARCHAR(100)     PRIMARY KEY,
  reliability_score DOUBLE PRECISION NOT NULL DEFAULT 0.7,
  last_updated     TIMESTAMP        NOT NULL DEFAULT now()
);

CREATE TABLE IF NOT EXISTS evidence (
  evidence_id            BIGSERIAL        PRIMARY KEY,
  transaction_id         UUID             NOT NULL REFERENCES transactions(transaction_id) ON DELETE CASCADE,
  source_id              VARCHAR(100)     NOT NULL REFERENCES evidence_sources(source_id),
  reported_state         VARCHAR(20)      NOT NULL,
  reliability_at_capture DOUBLE PRECISION NOT NULL,
  captured_at            TIMESTAMP        NOT NULL DEFAULT now()
);

CREATE TABLE IF NOT EXISTS resources (
  resource_id   VARCHAR(100) PRIMARY KEY,
  resource_type VARCHAR(50)  NOT NULL,
  status        VARCHAR(20)  NOT NULL DEFAULT 'AVAILABLE'
);

CREATE TABLE IF NOT EXISTS resource_reservations (
  reservation_id BIGSERIAL    PRIMARY KEY,
  resource_id    VARCHAR(100) NOT NULL REFERENCES resources(resource_id) ON DELETE CASCADE,
  transaction_id UUID         NOT NULL REFERENCES transactions(transaction_id) ON DELETE CASCADE,
  status         VARCHAR(20)  NOT NULL,
  reserved_at    TIMESTAMP    NOT NULL DEFAULT now(),
  expires_at     TIMESTAMP
);

-- 2. E-commerce Domain Tables
CREATE TABLE IF NOT EXISTS products (
  product_id     VARCHAR(100)   PRIMARY KEY,
  name           VARCHAR(255)   NOT NULL,
  description    TEXT,
  price          NUMERIC(10,2)  NOT NULL,
  stock_quantity INT            NOT NULL,
  created_at     TIMESTAMP      NOT NULL DEFAULT now()
);

CREATE TABLE IF NOT EXISTS orders (
  order_id       VARCHAR(100)   PRIMARY KEY,
  transaction_id UUID           REFERENCES transactions(transaction_id),
  customer_email VARCHAR(255)   NOT NULL,
  total_amount   NUMERIC(10,2)  NOT NULL,
  status         VARCHAR(50)    NOT NULL,
  created_at     TIMESTAMP      NOT NULL DEFAULT now(),
  updated_at     TIMESTAMP      NOT NULL DEFAULT now()
);

CREATE TABLE IF NOT EXISTS order_items (
  order_item_id BIGSERIAL      PRIMARY KEY,
  order_id      VARCHAR(100)   NOT NULL REFERENCES orders(order_id) ON DELETE CASCADE,
  product_id    VARCHAR(100)   NOT NULL REFERENCES products(product_id),
  quantity      INT            NOT NULL,
  price         NUMERIC(10,2)  NOT NULL
);

CREATE INDEX IF NOT EXISTS idx_orders_transaction_id ON orders(transaction_id);

-- 3. Seed Initial Catalog and Resource Locks
INSERT INTO products (product_id, name, description, price, stock_quantity)
VALUES
  ('PROD-KEYBOARD', 'Mechanical Gaming Keyboard', 'RGB Backlit Mechanical Keyboard with tactile switches', 89.99, 10),
  ('PROD-MOUSE', 'Wireless Precision Mouse', 'Ergonomic 2.4GHz wireless optical mouse with adjustable DPI', 49.99, 10),
  ('PROD-HEADPHONES', 'Noise-Cancelling Headphones', 'Over-ear active noise cancelling Bluetooth headphones', 149.99, 10),
  ('PROD-MONITOR', 'Ultra-Wide 4K Monitor', '34-inch curved IPS 4K gaming and productivity display', 399.99, 5)
ON CONFLICT (product_id) DO NOTHING;

INSERT INTO resources (resource_id, resource_type, status)
VALUES
  ('PRODUCT_PROD-KEYBOARD', 'INVENTORY', 'AVAILABLE'),
  ('PRODUCT_PROD-MOUSE', 'INVENTORY', 'AVAILABLE'),
  ('PRODUCT_PROD-HEADPHONES', 'INVENTORY', 'AVAILABLE'),
  ('PRODUCT_PROD-MONITOR', 'INVENTORY', 'AVAILABLE')
ON CONFLICT (resource_id) DO NOTHING;
