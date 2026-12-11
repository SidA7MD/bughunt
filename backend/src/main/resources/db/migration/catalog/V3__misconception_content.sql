-- Content of a misconception (docs/08-data-model.md, schema catalog), needed from phase 3 to play a hunt.
-- Additive: existing rows (none in phase 1 and 2) would get empty content, refused for PUBLISHED by the check below.
ALTER TABLE misconceptions
    ADD COLUMN title              text,
    ADD COLUMN wrong_belief       text,
    ADD COLUMN correct_conception text,
    ADD COLUMN why_tempting       text,
    ADD COLUMN symptoms           text[]      NOT NULL DEFAULT '{}',
    ADD COLUMN concept_tags       text[]      NOT NULL DEFAULT '{}',
    ADD COLUMN source_kind        text        NOT NULL DEFAULT 'CURATED' CHECK (source_kind IN ('CURATED', 'COURSE')),
    ADD COLUMN course_label       text        CHECK (course_label IS NULL OR length(course_label) BETWEEN 1 AND 120),
    ADD COLUMN author_id          uuid,
    ADD COLUMN published_at       timestamptz,
    ADD COLUMN rejection_reason   text,
    ADD COLUMN review_comment     text;

ALTER TABLE misconceptions
    ADD CONSTRAINT misconceptions_lengths CHECK (
        (title IS NULL OR length(title) BETWEEN 1 AND 120)
        AND (wrong_belief IS NULL OR length(wrong_belief) BETWEEN 1 AND 500)
        AND (correct_conception IS NULL OR length(correct_conception) BETWEEN 1 AND 1000)
        AND (why_tempting IS NULL OR length(why_tempting) BETWEEN 1 AND 1000)
        AND cardinality(symptoms) <= 10
        AND cardinality(concept_tags) <= 10
    ),
    -- A playable misconception is complete (docs/modules/misconceptions.md section 3): only complete ones are drawn.
    ADD CONSTRAINT misconceptions_published_complete CHECK (
        status NOT IN ('IN_REVIEW', 'PUBLISHED')
        OR (title IS NOT NULL AND wrong_belief IS NOT NULL AND correct_conception IS NOT NULL
            AND why_tempting IS NOT NULL AND cardinality(symptoms) >= 1)
    );

CREATE TABLE misconception_hints (
    misconception_id uuid NOT NULL REFERENCES misconceptions (id) ON DELETE CASCADE,
    level            integer NOT NULL CHECK (level BETWEEN 1 AND 3),
    text             text    NOT NULL CHECK (length(text) BETWEEN 1 AND 300),
    PRIMARY KEY (misconception_id, level)
);
