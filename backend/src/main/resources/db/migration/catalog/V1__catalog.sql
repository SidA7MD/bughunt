-- Catalogue (docs/08-data-model.md, schema catalog). Names are LocalizedText: the three interface languages.
CREATE TABLE subjects (
    id         uuid        PRIMARY KEY,
    names      jsonb       NOT NULL,
    icon       text        NOT NULL CHECK (icon ~ '^[a-z0-9-]{1,40}$'),
    active     boolean     NOT NULL DEFAULT true,
    created_at timestamptz NOT NULL DEFAULT now(),
    updated_at timestamptz NOT NULL DEFAULT now(),
    CONSTRAINT subjects_names_complete CHECK (
        jsonb_typeof(names) = 'object'
        AND length(names ->> 'ar') BETWEEN 1 AND 120
        AND length(names ->> 'fr') BETWEEN 1 AND 120
        AND length(names ->> 'en') BETWEEN 1 AND 120
    )
);

CREATE TABLE topics (
    id         uuid        PRIMARY KEY,
    subject_id uuid        NOT NULL REFERENCES subjects (id),
    names      jsonb       NOT NULL,
    active     boolean     NOT NULL DEFAULT true,
    created_at timestamptz NOT NULL DEFAULT now(),
    updated_at timestamptz NOT NULL DEFAULT now(),
    CONSTRAINT topics_names_complete CHECK (
        jsonb_typeof(names) = 'object'
        AND length(names ->> 'ar') BETWEEN 1 AND 120
        AND length(names ->> 'fr') BETWEEN 1 AND 120
        AND length(names ->> 'en') BETWEEN 1 AND 120
    )
);

CREATE INDEX topics_subject ON topics (subject_id) WHERE active;

-- Only the columns the catalogue reads need in phase 1 (which difficulties and languages are playable).
-- Authoring columns arrive with the misconception operations (phase 5), as additive migrations.
CREATE TABLE misconceptions (
    id         uuid        PRIMARY KEY,
    topic_id   uuid        NOT NULL REFERENCES topics (id),
    language   text        NOT NULL CHECK (language IN ('ar', 'fr', 'en')),
    difficulty text        NOT NULL CHECK (difficulty IN ('EASY', 'MEDIUM', 'HARD')),
    status     text        NOT NULL CHECK (status IN ('DRAFT', 'IN_REVIEW', 'PUBLISHED', 'REJECTED', 'ARCHIVED')),
    version    integer     NOT NULL DEFAULT 1,
    created_at timestamptz NOT NULL DEFAULT now(),
    updated_at timestamptz NOT NULL DEFAULT now()
);

-- Drawing a misconception (system design section 11.2).
CREATE INDEX misconceptions_drawable ON misconceptions (topic_id, language, difficulty) WHERE status = 'PUBLISHED';
