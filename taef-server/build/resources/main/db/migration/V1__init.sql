CREATE TABLE transactions (
  transaction_id UUID PRIMARY KEY,
  order_id       VARCHAR(100) NOT NULL,
  current_state  VARCHAR(30)  NOT NULL,
  created_at     TIMESTAMP    NOT NULL DEFAULT now(),
  updated_at     TIMESTAMP    NOT NULL DEFAULT now()
);

CREATE TABLE transaction_events (
  event_id       BIGSERIAL PRIMARY KEY,
  transaction_id UUID         NOT NULL REFERENCES transactions(transaction_id),
  from_state     VARCHAR(30),
  to_state       VARCHAR(30)  NOT NULL,
  reason         VARCHAR(255),
  occurred_at    TIMESTAMP    NOT NULL DEFAULT now()
);

CREATE TABLE evidence_sources (
  source_id        VARCHAR(100)     PRIMARY KEY,
  reliability_score DOUBLE PRECISION NOT NULL DEFAULT 0.7,
  last_updated     TIMESTAMP        NOT NULL DEFAULT now()
);

CREATE TABLE evidence (
  evidence_id          BIGSERIAL        PRIMARY KEY,
  transaction_id       UUID             NOT NULL REFERENCES transactions(transaction_id),
  source_id            VARCHAR(100)     NOT NULL REFERENCES evidence_sources(source_id),
  reported_state       VARCHAR(20)      NOT NULL,
  reliability_at_capture DOUBLE PRECISION NOT NULL,
  captured_at          TIMESTAMP        NOT NULL DEFAULT now()
);

CREATE TABLE resources (
  resource_id   VARCHAR(100) PRIMARY KEY,
  resource_type VARCHAR(50)  NOT NULL,
  status        VARCHAR(20)  NOT NULL DEFAULT 'AVAILABLE'
);

CREATE TABLE resource_reservations (
  reservation_id BIGSERIAL    PRIMARY KEY,
  resource_id    VARCHAR(100) NOT NULL REFERENCES resources(resource_id),
  transaction_id UUID         NOT NULL REFERENCES transactions(transaction_id),
  status         VARCHAR(20)  NOT NULL,
  reserved_at    TIMESTAMP    NOT NULL DEFAULT now(),
  expires_at     TIMESTAMP
);
