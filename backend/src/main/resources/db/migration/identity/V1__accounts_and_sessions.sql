-- Identity (docs/08-data-model.md, docs/02-authentication-and-sessions.md, ADR 0013).
-- The e-mail address is personal data: encrypted (AES-256-GCM, key outside the database) and found by HMAC.
CREATE TABLE accounts (
    id              uuid        PRIMARY KEY,
    email_hmac      bytea       NOT NULL UNIQUE CHECK (length(email_hmac) = 32),
    email_encrypted text        NOT NULL,
    roles           text[]      NOT NULL,
    status          text        NOT NULL CHECK (status IN ('ACTIVE', 'SUSPENDED')),
    language        text        NOT NULL CHECK (language IN ('ar', 'fr', 'en')),
    display_name    text        CHECK (display_name IS NULL OR length(display_name) BETWEEN 1 AND 40),
    version         integer     NOT NULL DEFAULT 1,
    created_at      timestamptz NOT NULL,
    updated_at      timestamptz NOT NULL,
    CONSTRAINT accounts_every_account_is_a_learner CHECK ('LEARNER' = ANY (roles)),
    CONSTRAINT accounts_known_roles CHECK (roles <@ ARRAY['LEARNER', 'INSTRUCTOR', 'ADMIN']::text[])
);

-- One session per installation; at most five active per account (enforced by the service).
CREATE TABLE sessions (
    id              uuid        PRIMARY KEY,
    account_id      uuid        NOT NULL REFERENCES accounts (id) ON DELETE CASCADE,
    installation_id uuid        NOT NULL,
    platform        text        NOT NULL CHECK (platform IN ('ANDROID', 'IOS', 'WEB')),
    app_version     text        NOT NULL,
    created_at      timestamptz NOT NULL,
    last_seen_at    timestamptz NOT NULL,
    revoked_at      timestamptz
);

CREATE INDEX sessions_active_by_account ON sessions (account_id, created_at) WHERE revoked_at IS NULL;

-- Refresh tokens: only a SHA-256 hash is stored. The next pair is kept encrypted for the 30-second grace window only.
CREATE TABLE refresh_tokens (
    id                   uuid        PRIMARY KEY,
    session_id           uuid        NOT NULL REFERENCES sessions (id) ON DELETE CASCADE,
    token_hash           bytea       NOT NULL UNIQUE CHECK (length(token_hash) = 32),
    created_at           timestamptz NOT NULL,
    expires_at           timestamptz NOT NULL,
    used_at              timestamptz,
    replaced_by          uuid        REFERENCES refresh_tokens (id) ON DELETE SET NULL,
    grace_pair_encrypted text,
    CONSTRAINT refresh_tokens_grace_only_once_used CHECK (grace_pair_encrypted IS NULL OR used_at IS NOT NULL)
);

CREATE INDEX refresh_tokens_by_session ON refresh_tokens (session_id);
