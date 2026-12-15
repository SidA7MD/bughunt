-- Authoring by instructors (docs/modules/misconceptions.md), with the operations of phase 5.

-- listMyMisconceptions: the author's misconceptions, most recently updated first.
CREATE INDEX misconceptions_by_author ON misconceptions (author_id, updated_at DESC, id DESC)
    WHERE author_id IS NOT NULL;

-- Every misconception written by an instructor has an author; curated seeds have none.
ALTER TABLE misconceptions
    ADD CONSTRAINT misconceptions_course_has_author CHECK (source_kind = 'CURATED' OR author_id IS NOT NULL),
    ADD CONSTRAINT misconceptions_rejection CHECK (
        rejection_reason IS NULL OR rejection_reason IN
            ('INACCURATE', 'TOO_OBVIOUS', 'DUPLICATE', 'UNSAFE_CONTENT', 'INCOMPLETE', 'OTHER')
    ),
    ADD CONSTRAINT misconceptions_review_comment CHECK (
        review_comment IS NULL OR length(review_comment) BETWEEN 1 AND 500
    );
