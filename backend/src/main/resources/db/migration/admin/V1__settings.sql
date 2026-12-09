-- Settings S-01 to S-09 (docs/modules/admin.md section 2): the only source of these limits, never a constant in code.
-- Defaults and bounds come from that table. Changes go through updateSettings (phase 6) with an audit entry.
CREATE TABLE settings (
    key        text        PRIMARY KEY,
    value      integer     NOT NULL,
    version    integer     NOT NULL DEFAULT 1,
    updated_at timestamptz NOT NULL DEFAULT now(),
    CONSTRAINT settings_value_in_bounds CHECK (
        CASE key
            WHEN 'S-01' THEN value BETWEEN 5 AND 100
            WHEN 'S-02' THEN value BETWEEN 1 AND 10
            WHEN 'S-03' THEN value BETWEEN 0 AND 3
            WHEN 'S-04' THEN value BETWEEN 10 AND 10080
            WHEN 'S-05' THEN value BETWEEN 1 AND 100
            WHEN 'S-06' THEN value BETWEEN 0 AND 100
            WHEN 'S-07' THEN value BETWEEN 10 AND 2000
            WHEN 'S-08' THEN value BETWEEN 1 AND 10000
            WHEN 'S-09' THEN value BETWEEN 1 AND 10
            ELSE false
        END
    )
);

INSERT INTO settings (key, value) VALUES
    ('S-01', 20),
    ('S-02', 3),
    ('S-03', 3),
    ('S-04', 60),
    ('S-05', 10),
    ('S-06', 10),
    ('S-07', 200),
    ('S-08', 200),
    ('S-09', 3);
