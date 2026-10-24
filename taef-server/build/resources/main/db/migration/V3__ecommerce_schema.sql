-- INVENTORY INVARIANT DOCUMENTATION
-- products.stock_quantity is the CATALOG display stock.
-- TAEF's resources table tracks RECOVERY LOCK status (AVAILABLE/RESERVED/COMMITTED).
-- These are independent: committing a TAEF reservation does NOT decrement
-- products.stock_quantity. Stock decrement happens in the checkout coordinator
-- (Phase 12) when the order is finalized.
-- The correlation naming convention (PRODUCT_<productId>) allows Phase 12's
-- checkout service to map between the two domains.

CREATE TABLE products (
  product_id     VARCHAR(100)   PRIMARY KEY,
  name           VARCHAR(255)   NOT NULL,
  description    TEXT,
  price          NUMERIC(10,2)  NOT NULL,
  stock_quantity INT            NOT NULL,
  created_at     TIMESTAMP      NOT NULL DEFAULT now()
);

CREATE TABLE orders (
  order_id       VARCHAR(100)   PRIMARY KEY,
  transaction_id UUID           REFERENCES transactions(transaction_id),
  customer_email VARCHAR(255)   NOT NULL,
  total_amount   NUMERIC(10,2)  NOT NULL,
  status         VARCHAR(50)    NOT NULL,
  created_at     TIMESTAMP      NOT NULL DEFAULT now(),
  updated_at     TIMESTAMP      NOT NULL DEFAULT now()
);

CREATE TABLE order_items (
  order_item_id BIGSERIAL      PRIMARY KEY,
  order_id      VARCHAR(100)   NOT NULL REFERENCES orders(order_id) ON DELETE CASCADE,
  product_id    VARCHAR(100)   NOT NULL REFERENCES products(product_id),
  quantity      INT            NOT NULL,
  price         NUMERIC(10,2)  NOT NULL
);

CREATE INDEX idx_orders_transaction_id ON orders(transaction_id);

-- Seed products
INSERT INTO products (product_id, name, description, price, stock_quantity)
VALUES
  ('PROD-KEYBOARD', 'Mechanical Gaming Keyboard', 'RGB Backlit Mechanical Keyboard with tactile switches', 89.99, 10),
  ('PROD-MOUSE', 'Wireless Precision Mouse', 'Ergonomic 2.4GHz wireless optical mouse with adjustable DPI', 49.99, 10),
  ('PROD-HEADPHONES', 'Noise-Cancelling Headphones', 'Over-ear active noise cancelling Bluetooth headphones', 149.99, 10),
  ('PROD-MONITOR', 'Ultra-Wide 4K Monitor', '34-inch curved IPS 4K gaming and productivity display', 399.99, 5);

-- Seed corresponding TAEF resource rows for recovery lock tracking
INSERT INTO resources (resource_id, resource_type, status)
VALUES
  ('PRODUCT_PROD-KEYBOARD', 'INVENTORY', 'AVAILABLE'),
  ('PRODUCT_PROD-MOUSE', 'INVENTORY', 'AVAILABLE'),
  ('PRODUCT_PROD-HEADPHONES', 'INVENTORY', 'AVAILABLE'),
  ('PRODUCT_PROD-MONITOR', 'INVENTORY', 'AVAILABLE');
