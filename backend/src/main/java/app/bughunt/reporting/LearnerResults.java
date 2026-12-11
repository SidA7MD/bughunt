package app.bughunt.reporting;

import java.time.Instant;
import java.util.UUID;

/**
 * Public interface of the Reporting module for the Game module: called in the transaction that resolves a PRACTICE or
 * CLASS hunt (docs/08-data-model.md section 3, step 4). TRIAL hunts never call it.
 */
public interface LearnerResults {

    /** Keeps the best result per learner and misconception and counts the play. */
    void record(UUID learnerId, UUID misconceptionId, Result result, Instant playedAt);

    /** Result of one hunt (docs/modules/reports-and-classes.md), best first. */
    enum Result {
        MASTERED,
        DETECTED_NOT_CORRECTED,
        BLIND_SPOT
    }
}
