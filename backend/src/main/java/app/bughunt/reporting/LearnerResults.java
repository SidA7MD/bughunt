package app.bughunt.reporting;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * Public interface of the Reporting module for the Game module: called in the transaction that resolves a PRACTICE or
 * CLASS hunt (docs/08-data-model.md section 3, step 4). TRIAL hunts never call it.
 */
public interface LearnerResults {

    /** Keeps the best result per learner and misconception and counts the play. */
    void record(UUID learnerId, UUID misconceptionId, Result result, Instant playedAt);

    /**
     * Topics to practise next, as {@code getMyReport} orders them: topics of blind spots first, then of
     * detected-not-corrected misconceptions, each group most recently played first. Read by the debrief.
     */
    List<UUID> recommendedTopics(UUID learnerId, int limit);

    /** Result of one hunt (docs/modules/reports-and-classes.md), best first. */
    enum Result {
        MASTERED,
        DETECTED_NOT_CORRECTED,
        BLIND_SPOT
    }
}
