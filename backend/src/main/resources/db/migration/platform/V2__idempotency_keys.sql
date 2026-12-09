-- Idempotency keys (docs/04-idempotency-and-concurrency.md section 1.3), scoped by (account, key), kept 24 hours.
-- A completed key holds either the stored success response or the stored business refusal, never both.
CREATE TABLE idempotency_keys (
    account_id          uuid        NOT NULL,
    key                 uuid        NOT NULL,
    request_hash        bytea       NOT NULL CHECK (length(request_hash) = 32),
    state               text        NOT NULL CHECK (state IN ('IN_PROGRESS', 'COMPLETED')),
    response_status     integer,
    response_location   text,
    response_body       text,
    refusal_code        text,
    refusal_errors      jsonb,
    refusal_remaining   integer,
    refusal_retry_after integer,
    created_at          timestamptz NOT NULL,
    updated_at          timestamptz NOT NULL,
    expires_at          timestamptz NOT NULL,
    PRIMARY KEY (account_id, key),
    CONSTRAINT idempotency_keys_outcome CHECK (
        (state = 'IN_PROGRESS' AND response_status IS NULL AND refusal_code IS NULL)
        OR (state = 'COMPLETED' AND (response_status IS NULL) <> (refusal_code IS NULL))
    )
);

CREATE INDEX idempotency_keys_purge ON idempotency_keys (expires_at);
