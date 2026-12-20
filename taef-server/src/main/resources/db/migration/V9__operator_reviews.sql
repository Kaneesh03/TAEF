CREATE TABLE operator_reviews (
    request_id UUID PRIMARY KEY,
    transaction_id UUID NOT NULL REFERENCES transactions(transaction_id),
    operator_name TEXT NOT NULL,
    action TEXT NOT NULL,
    remarks TEXT NOT NULL,
    evidence TEXT NOT NULL,
    result TEXT NOT NULL,
    previous_retries INTEGER NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now()
);
CREATE INDEX operator_reviews_history ON operator_reviews(transaction_id,created_at DESC);
ALTER TABLE operator_reviews ENABLE ROW LEVEL SECURITY;
