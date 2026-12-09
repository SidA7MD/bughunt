package app.bughunt.identity;

import java.util.UUID;

/**
 * Counters shown by getMe ({@code MeStats}), provided by the Reporting module. Declared here so that Identity never
 * depends on Reporting.
 */
public interface LearnerStats {

    Counts of(UUID learnerId);

    record Counts(int huntsPlayed, int mastered, int detectedNotCorrected, int blindSpots) {
    }
}
