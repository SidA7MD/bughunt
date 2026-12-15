-- Audit log (docs/modules/admin.md section 3, docs/08-data-model.md): one entry per administration write, in the same
-- transaction as the change. Append-only, each entry chained to the previous one by SHA-256.

CREATE TABLE audit_events (
    id              uuid        PRIMARY KEY,
    sequence        bigint      NOT NULL UNIQUE CHECK (sequence >= 1),
    occurred_at     timestamptz NOT NULL,
    actor_id        uuid        NOT NULL,
    -- E-mail named by the verified Cloudflare Access token (ADR 0007).
    access_identity text        NOT NULL CHECK (length(access_identity) BETWEEN 1 AND 320),
    action          text        NOT NULL CHECK (action IN ('SETTINGS_UPDATE', 'ACCOUNT_UPDATE', 'MISCONCEPTION_REVIEW')),
    target_type     text        NOT NULL CHECK (target_type IN ('SETTINGS', 'ACCOUNT', 'MISCONCEPTION')),
    target_id       uuid,
    -- FieldChange items: {"field", "before", "after"}.
    changes         jsonb       NOT NULL CHECK (jsonb_typeof(changes) = 'array' AND jsonb_array_length(changes) <= 50),
    reason          text        CHECK (reason IS NULL OR length(reason) BETWEEN 1 AND 500),
    trace_id        text        NOT NULL CHECK (trace_id ~ '^[0-9a-f]{32}$'),
    previous_hash   text        CHECK (previous_hash ~ '^[0-9a-f]{64}$'),
    hash            text        NOT NULL CHECK (hash ~ '^[0-9a-f]{64}$'),
    -- Only the first entry has no predecessor.
    CONSTRAINT audit_events_chain_start CHECK ((sequence = 1) = (previous_hash IS NULL)),
    CONSTRAINT audit_events_target CHECK ((target_type = 'SETTINGS') = (target_id IS NULL))
);

-- The application owns this table, so a missing grant alone would not stop it: the database refuses any rewrite.
CREATE FUNCTION audit_events_append_only() RETURNS trigger
    LANGUAGE plpgsql AS $$
BEGIN
    RAISE EXCEPTION 'admin.audit_events is append-only' USING ERRCODE = 'insufficient_privilege';
END;
$$;

CREATE TRIGGER audit_events_no_update_or_delete
    BEFORE UPDATE OR DELETE ON audit_events
    FOR EACH ROW EXECUTE FUNCTION audit_events_append_only();

CREATE TRIGGER audit_events_no_truncate
    BEFORE TRUNCATE ON audit_events
    FOR EACH STATEMENT EXECUTE FUNCTION audit_events_append_only();
