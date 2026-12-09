-- Rate limits in PostgreSQL counters (ADR 0010): one row per bucket and fixed window.
-- A bucket never holds a raw address or account id in clear for anonymous callers: see RateLimiter.
CREATE TABLE rate_limit_windows (
    bucket       text        NOT NULL,
    window_start timestamptz NOT NULL,
    hits         integer     NOT NULL CHECK (hits > 0),
    PRIMARY KEY (bucket, window_start)
);

CREATE INDEX rate_limit_windows_purge ON rate_limit_windows (window_start);
