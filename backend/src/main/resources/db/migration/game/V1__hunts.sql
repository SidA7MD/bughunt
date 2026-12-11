-- Game (docs/08-data-model.md, schema game): hunts, turns, diagnoses, daily quotas.
-- Hints (hunt_hints) and flags (turn_flags) arrive with their operations in phase 4.
CREATE TABLE hunts (
    id                      uuid        PRIMARY KEY,
    learner_id              uuid        NOT NULL,
    misconception_id        uuid        NOT NULL,
    topic_id                uuid        NOT NULL,
    language                text        NOT NULL CHECK (language IN ('ar', 'fr', 'en')),
    code_switching          boolean     NOT NULL,
    difficulty              text        NOT NULL CHECK (difficulty IN ('EASY', 'MEDIUM', 'HARD')),
    mode                    text        NOT NULL CHECK (mode IN ('PRACTICE', 'CLASS', 'TRIAL')),
    class_id                uuid,
    status                  text        NOT NULL CHECK (status IN ('ACTIVE', 'CORRECTING', 'SOLVED', 'REVEALED', 'EXPIRED')),
    outcome                 text        CHECK (outcome IN ('SPOTTED_AND_FIXED', 'SPOTTED_NOT_FIXED', 'MISSED', 'ABANDONED')),
    persona_name            text        NOT NULL CHECK (length(persona_name) BETWEEN 1 AND 40),
    persona_avatar          text        NOT NULL CHECK (persona_avatar ~ '^[a-z0-9-]{1,32}$'),
    turn_count              integer     NOT NULL DEFAULT 0 CHECK (turn_count >= 0),
    turn_limit              integer     NOT NULL CHECK (turn_limit BETWEEN 1 AND 100),
    diagnosis_attempts_used integer     NOT NULL DEFAULT 0 CHECK (diagnosis_attempts_used >= 0),
    diagnosis_attempt_limit integer     NOT NULL CHECK (diagnosis_attempt_limit BETWEEN 1 AND 10),
    hint_limit              integer     NOT NULL CHECK (hint_limit BETWEEN 0 AND 5),
    hint_penalty            integer     NOT NULL CHECK (hint_penalty BETWEEN 0 AND 100),
    pending_job_kind        text        CHECK (pending_job_kind IN ('TURN', 'DIAGNOSIS')),
    pending_job_id          uuid,
    score                   jsonb,
    symptom_turns           integer[]   NOT NULL DEFAULT '{}',
    correction_turn         integer,
    created_at              timestamptz NOT NULL,
    updated_at              timestamptz NOT NULL,
    last_activity_at        timestamptz NOT NULL,
    expires_at              timestamptz NOT NULL,
    resolved_at             timestamptz,
    version                 integer     NOT NULL DEFAULT 1 CHECK (version >= 1),
    -- Budgets never exceeded (docs/04-idempotency-and-concurrency.md section 3.3).
    CONSTRAINT hunts_turn_budget CHECK (turn_count <= turn_limit),
    CONSTRAINT hunts_attempt_budget CHECK (diagnosis_attempts_used <= diagnosis_attempt_limit),
    CONSTRAINT hunts_pending_pair CHECK ((pending_job_kind IS NULL) = (pending_job_id IS NULL)),
    -- A resolved hunt has an outcome, a resolution time and a score, and nothing pending; an open one has none.
    CONSTRAINT hunts_resolution CHECK (
        (status IN ('ACTIVE', 'CORRECTING') AND outcome IS NULL AND resolved_at IS NULL AND score IS NULL)
        OR (status IN ('SOLVED', 'REVEALED', 'EXPIRED') AND outcome IS NOT NULL AND resolved_at IS NOT NULL
            AND score IS NOT NULL AND pending_job_id IS NULL)
    ),
    CONSTRAINT hunts_class_mode CHECK ((mode = 'CLASS') = (class_id IS NOT NULL))
);

-- Active hunt limit (system design section 11.2) and the expiry task.
CREATE INDEX hunts_unresolved ON hunts (learner_id) WHERE status IN ('ACTIVE', 'CORRECTING');
CREATE INDEX hunts_expiry ON hunts (expires_at) WHERE status IN ('ACTIVE', 'CORRECTING');
-- listMyHunts: most recent activity first.
CREATE INDEX hunts_by_activity ON hunts (learner_id, last_activity_at DESC, id DESC);

CREATE TABLE turns (
    id              uuid        PRIMARY KEY,
    hunt_id         uuid        NOT NULL REFERENCES hunts (id) ON DELETE CASCADE,
    number          integer     NOT NULL CHECK (number >= 1),
    status          text        NOT NULL CHECK (status IN ('PENDING', 'COMPLETED', 'FAILED')),
    learner_message text        NOT NULL CHECK (length(learner_message) BETWEEN 1 AND 2000),
    reply_text      text        CHECK (reply_text IS NULL OR length(reply_text) BETWEEN 1 AND 2000),
    reply_reaction  text        CHECK (reply_reaction IN ('NEUTRAL', 'CONFUSED', 'CONFIDENT', 'INSISTS', 'AHA')),
    reply_language  text        CHECK (reply_language IN ('ar', 'fr', 'en')),
    shows_symptom   boolean,
    failure_code    text        CHECK (failure_code IN ('GENERATION_FAILED', 'GENERATION_TIMEOUT', 'REPLY_BLOCKED')),
    prompt_version  text,
    created_at      timestamptz NOT NULL,
    completed_at    timestamptz,
    UNIQUE (hunt_id, number),
    CONSTRAINT turns_outcome CHECK (
        (status = 'PENDING' AND reply_text IS NULL AND failure_code IS NULL AND completed_at IS NULL)
        OR (status = 'COMPLETED' AND reply_text IS NOT NULL AND reply_reaction IS NOT NULL
            AND reply_language IS NOT NULL AND shows_symptom IS NOT NULL AND failure_code IS NULL
            AND completed_at IS NOT NULL)
        OR (status = 'FAILED' AND reply_text IS NULL AND failure_code IS NOT NULL AND completed_at IS NOT NULL)
    )
);

-- One pending evaluation per hunt, last defence behind hunts.pending_job_id.
CREATE UNIQUE INDEX turns_one_pending ON turns (hunt_id) WHERE status = 'PENDING';

CREATE TABLE diagnoses (
    id             uuid        PRIMARY KEY,
    hunt_id        uuid        NOT NULL REFERENCES hunts (id) ON DELETE CASCADE,
    attempt_number integer     NOT NULL CHECK (attempt_number >= 1),
    statement      text        NOT NULL CHECK (length(statement) BETWEEN 10 AND 500),
    status         text        NOT NULL CHECK (status IN ('PENDING', 'EVALUATED', 'FAILED')),
    verdict        text        CHECK (verdict IN ('MATCH', 'PARTIAL', 'MISS')),
    feedback_code  text        CHECK (feedback_code IN
                                   ('CORRECT', 'RIGHT_AREA_WRONG_BELIEF', 'DESCRIBES_SYMPTOM_NOT_BELIEF', 'TOO_VAGUE',
                                    'UNRELATED')),
    created_at     timestamptz NOT NULL,
    evaluated_at   timestamptz,
    CONSTRAINT diagnoses_outcome CHECK (
        (status = 'PENDING' AND verdict IS NULL AND feedback_code IS NULL AND evaluated_at IS NULL)
        OR (status = 'EVALUATED' AND verdict IS NOT NULL AND feedback_code IS NOT NULL AND evaluated_at IS NOT NULL)
        OR (status = 'FAILED' AND verdict IS NULL AND feedback_code IS NULL AND evaluated_at IS NOT NULL)
    )
);

-- A FAILED evaluation does not use its attempt: the next diagnosis takes the same number.
CREATE UNIQUE INDEX diagnoses_attempt ON diagnoses (hunt_id, attempt_number) WHERE status <> 'FAILED';
CREATE UNIQUE INDEX diagnoses_one_pending ON diagnoses (hunt_id) WHERE status = 'PENDING';

-- S-05 and S-07, per learner and UTC day. The row is also the per-learner lock of createHunt.
CREATE TABLE daily_quotas (
    learner_id    uuid    NOT NULL,
    day           date    NOT NULL,
    hunts_started integer NOT NULL DEFAULT 0 CHECK (hunts_started >= 0),
    turns_sent    integer NOT NULL DEFAULT 0 CHECK (turns_sent >= 0),
    PRIMARY KEY (learner_id, day)
);
