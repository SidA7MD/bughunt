-- Best result per learner and misconception (docs/08-data-model.md, schema reporting). Written in the transaction that
-- resolves a PRACTICE or CLASS hunt (phase 3 and 4); read by getMe for its counters and by getMyReport.
CREATE TABLE learner_misconception_results (
    learner_id       uuid        NOT NULL,
    misconception_id uuid        NOT NULL,
    best_result      text        NOT NULL CHECK (best_result IN ('MASTERED', 'DETECTED_NOT_CORRECTED', 'BLIND_SPOT')),
    times_played     integer     NOT NULL CHECK (times_played >= 1),
    last_played_at   timestamptz NOT NULL,
    PRIMARY KEY (learner_id, misconception_id)
);
