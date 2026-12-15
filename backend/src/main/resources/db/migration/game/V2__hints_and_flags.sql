-- Hints revealed and turns reported (docs/08-data-model.md, schema game), with createHint and flagTurn in phase 4.

-- A hint is never paid twice: one row per level and hunt (docs/04-idempotency-and-concurrency.md section 3.3).
-- points_cost is the hunt's hint penalty (S-06 fixed at creation), kept with the hint for the score.
CREATE TABLE hunt_hints (
    hunt_id     uuid        NOT NULL REFERENCES hunts (id) ON DELETE CASCADE,
    level       integer     NOT NULL CHECK (level BETWEEN 1 AND 3),
    id          uuid        NOT NULL UNIQUE,
    points_cost integer     NOT NULL CHECK (points_cost BETWEEN 0 AND 100),
    created_at  timestamptz NOT NULL,
    PRIMARY KEY (hunt_id, level)
);

-- One report per learner and turn. The reporter is the hunt's learner; the row goes with the hunt.
CREATE TABLE turn_flags (
    id          uuid        PRIMARY KEY,
    turn_id     uuid        NOT NULL REFERENCES turns (id) ON DELETE CASCADE,
    reporter_id uuid        NOT NULL,
    reason      text        NOT NULL CHECK (reason IN ('BROKE_CHARACTER', 'REVEALED_MISCONCEPTION',
                                                       'INCONSISTENT_BELIEF', 'WRONG_LANGUAGE', 'INAPPROPRIATE',
                                                       'OTHER')),
    comment     text        CHECK (comment IS NULL OR length(comment) BETWEEN 1 AND 500),
    created_at  timestamptz NOT NULL,
    UNIQUE (turn_id, reporter_id)
);
