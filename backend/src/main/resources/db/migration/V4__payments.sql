CREATE TABLE payments (
    id                 BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    user_id            BIGINT       NOT NULL REFERENCES users (id),
    -- The key the client sent. Scoped per user so one user's keys can never collide with another's.
    idempotency_key    VARCHAR(64)  NOT NULL,
    amount_cents       INT          NOT NULL,
    -- TIMED_OUT means "the provider did not answer": we do NOT know whether money moved.
    status             VARCHAR(20)  NOT NULL DEFAULT 'PENDING',
    provider_reference VARCHAR(100),
    failure_reason     VARCHAR(100),
    created_at         TIMESTAMPTZ  NOT NULL DEFAULT now(),
    updated_at         TIMESTAMPTZ  NOT NULL DEFAULT now(),
    CONSTRAINT ck_payments_amount CHECK (amount_cents >= 0),
    CONSTRAINT ck_payments_status CHECK (status IN
        ('PENDING', 'SUCCEEDED', 'DECLINED', 'TIMED_OUT', 'REFUNDED', 'REFUND_FAILED')),
    -- Last line of defence against charging twice: one payment row per (user, key), whatever the code does.
    CONSTRAINT uq_payments_user_key UNIQUE (user_id, idempotency_key)
);

CREATE TABLE idempotency_records (
    id              BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    user_id         BIGINT      NOT NULL REFERENCES users (id),
    idempotency_key VARCHAR(64) NOT NULL,
    -- SHA-256 (hex) of the request, so the same key sent with a different request is detected and rejected.
    -- VARCHAR, not CHAR: CHAR would pad the value with spaces and break equality checks.
    request_hash    VARCHAR(64) NOT NULL,
    status          VARCHAR(20) NOT NULL,
    response_status INT,
    response_body   TEXT,
    -- When processing started. Reset when a crashed request is taken over (see IdempotencyService).
    created_at      TIMESTAMPTZ NOT NULL DEFAULT now(),
    completed_at    TIMESTAMPTZ,
    CONSTRAINT ck_idempotency_status CHECK (status IN ('IN_PROGRESS', 'COMPLETED')),
    -- Claiming a key is an INSERT against this constraint: exactly one concurrent request can win it.
    CONSTRAINT uq_idempotency_user_key UNIQUE (user_id, idempotency_key)
);

-- Nullable: bookings made in Phase 3 had no payment. UNIQUE: one payment can fund at most one booking.
ALTER TABLE bookings ADD COLUMN payment_id BIGINT UNIQUE REFERENCES payments (id);
