-- Per-account feed (docs/06-realtime.md section 4): written in the business transaction, signalled by pg_notify on commit.
-- The counter row is locked by the writing transaction, so sequences grow in commit order without gaps per account.
CREATE TABLE feed_counters (
    account_id     uuid   PRIMARY KEY,
    last_sequence  bigint NOT NULL CHECK (last_sequence >= 0),
    -- Highest sequence removed by the 30-day purge: a sync from before it must resynchronise.
    purged_through bigint NOT NULL DEFAULT 0 CHECK (purged_through >= 0)
);

CREATE TABLE user_feed (
    account_id       uuid        NOT NULL,
    sequence         bigint      NOT NULL CHECK (sequence >= 1),
    type             text        NOT NULL,
    resource_type    text        NOT NULL CHECK (resource_type IN
                                     ('HUNT', 'TURN', 'DIAGNOSIS', 'REPORT', 'MISCONCEPTION', 'CLASS', 'TURN_FLAG')),
    resource_id      uuid        NOT NULL,
    parent_id        uuid,
    resource_version integer     CHECK (resource_version IS NULL OR resource_version >= 1),
    occurred_at      timestamptz NOT NULL,
    PRIMARY KEY (account_id, sequence)
);

CREATE INDEX user_feed_purge ON user_feed (occurred_at);
