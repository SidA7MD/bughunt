-- Outbox (docs/08-data-model.md, schema platform): work the worker does after commit, never inside a transaction.
-- job_key is unique: one AI call per turn or diagnosis, whatever the retries (docs/04 section 3.3).
CREATE TABLE outbox (
    id              uuid        PRIMARY KEY,
    kind            text        NOT NULL CHECK (kind IN ('GENERATE_REPLY', 'JUDGE_DIAGNOSIS', 'SEND_EMAIL')),
    job_key         text        NOT NULL UNIQUE CHECK (length(job_key) BETWEEN 1 AND 200),
    payload         jsonb       NOT NULL,
    status          text        NOT NULL CHECK (status IN ('PENDING', 'DONE', 'FAILED')),
    attempts        integer     NOT NULL DEFAULT 0 CHECK (attempts >= 0),
    next_attempt_at timestamptz NOT NULL,
    -- Lease of the worker that took the job: another worker takes it again only after it ends.
    locked_until    timestamptz,
    created_at      timestamptz NOT NULL,
    updated_at      timestamptz NOT NULL
);

CREATE INDEX outbox_ready ON outbox (next_attempt_at) WHERE status = 'PENDING';
CREATE INDEX outbox_purge ON outbox (updated_at) WHERE status <> 'PENDING';
