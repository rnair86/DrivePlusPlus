ALTER TABLE payments ADD COLUMN idempotency_key UUID;

CREATE UNIQUE INDEX idx_payments_idempotency_key
    ON payments (idempotency_key)
    WHERE idempotency_key IS NOT NULL;
