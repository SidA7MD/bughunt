package app.bughunt.classes;

import java.util.Collection;
import java.util.List;
import java.util.UUID;

/**
 * Resolved CLASS hunts, provided by the Game module (which implements it). Declared here so that Classes never
 * depends on Game: Game already depends on Classes to check membership.
 */
public interface ClassHunts {

    /** Resolved hunts started with this class id by these learners; never PRACTICE or TRIAL hunts. */
    List<Play> resolved(UUID classId, Collection<UUID> learnerIds);

    /** One resolved hunt: who played which misconception, and how it ended ({@code HuntOutcome}). */
    record Play(UUID learnerId, UUID misconceptionId, String outcome) {
    }
}
