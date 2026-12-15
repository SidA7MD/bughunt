-- Classes (docs/08-data-model.md, schema classes; docs/modules/reports-and-classes.md).

CREATE TABLE classes (
    id            uuid        PRIMARY KEY,
    instructor_id uuid        NOT NULL,
    name          text        NOT NULL CHECK (length(name) BETWEEN 1 AND 80),
    -- Six characters without 0, O, 1 or I.
    join_code     text        NOT NULL UNIQUE CHECK (join_code ~ '^[A-HJ-NP-Z2-9]{6}$'),
    member_count  integer     NOT NULL DEFAULT 0 CHECK (member_count >= 0),
    -- S-08 at creation.
    member_limit  integer     NOT NULL CHECK (member_limit BETWEEN 1 AND 10000),
    created_at    timestamptz NOT NULL,
    version       integer     NOT NULL DEFAULT 1 CHECK (version >= 1),
    -- Class never over its limit, with the class row locked (docs/08-data-model.md section 4).
    CONSTRAINT classes_member_limit CHECK (member_count <= member_limit)
);

-- listMyClasses: newest first.
CREATE INDEX classes_by_instructor ON classes (instructor_id, created_at DESC, id DESC);

CREATE TABLE class_memberships (
    id               uuid        PRIMARY KEY,
    class_id         uuid        NOT NULL REFERENCES classes (id) ON DELETE CASCADE,
    learner_id       uuid        NOT NULL,
    consent_to_share boolean     NOT NULL,
    joined_at        timestamptz NOT NULL,
    UNIQUE (class_id, learner_id)
);

-- listMyClassMemberships: newest first.
CREATE INDEX class_memberships_by_learner ON class_memberships (learner_id, joined_at DESC, id DESC);
