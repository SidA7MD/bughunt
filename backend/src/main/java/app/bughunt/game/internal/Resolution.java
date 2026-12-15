package app.bughunt.game.internal;

import app.bughunt.realtime.EventType;
import app.bughunt.realtime.Feed;
import app.bughunt.realtime.ResourceType;
import app.bughunt.reporting.LearnerResults;
import java.time.Instant;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import tools.jackson.databind.json.JsonMapper;

/**
 * Hunt resolution in one transaction, whatever resolves it (docs/08-data-model.md section 3): status, outcome and
 * score, the learner's result for PRACTICE and CLASS hunts, then {@code hunt.resolved} (or {@code hunt.expired}) and
 * {@code report.updated}. A pending turn or diagnosis is failed: its late result will be discarded.
 */
@Component
class Resolution {

    private final Hunts hunts;
    private final Turns turns;
    private final Diagnoses diagnoses;
    private final Hints hints;
    private final LearnerResults results;
    private final Feed feed;
    private final JsonMapper json;

    Resolution(Hunts hunts, Turns turns, Diagnoses diagnoses, Hints hints, LearnerResults results, Feed feed,
            JsonMapper json) {
        this.hunts = hunts;
        this.turns = turns;
        this.diagnoses = diagnoses;
        this.hints = hints;
        this.results = results;
        this.feed = feed;
        this.json = json;
    }

    /**
     * Resolves a hunt the caller has locked and found unresolved.
     *
     * @param turnsUsed turns counted at resolution, including a turn completed in this same transaction
     * @return the hunt version after resolution
     */
    int resolve(Hunts.Hunt hunt, String status, String outcome, int turnsUsed, Instant now) {
        if (!TransactionSynchronizationManager.isActualTransactionActive() || hunt.resolved()) {
            throw new IllegalStateException("Resolve an unresolved hunt locked in the current transaction");
        }
        if ("TURN".equals(hunt.pendingJobKind())) {
            turns.fail(hunt.pendingJobId(), "GENERATION_FAILED", null, now);
        } else if ("DIAGNOSIS".equals(hunt.pendingJobKind())) {
            diagnoses.fail(hunt.pendingJobId(), now);
        }
        boolean solved = "SOLVED".equals(status);
        Scoring.Score score = Scoring.score(diagnoses.matchedAttempt(hunt.id()), solved, hints.count(hunt.id()),
                hunt.hintPenalty(), hunt.turnLimit() - turnsUsed);
        hunts.resolve(hunt.id(), status, outcome, json.writeValueAsString(score), now);
        int version = hunts.lock(hunt.id()).orElseThrow().version();
        boolean counted = !"TRIAL".equals(hunt.mode());
        if (counted) {
            results.record(hunt.learnerId(), hunt.misconceptionId(), result(outcome), now);
        }
        EventType type = "EXPIRED".equals(status) ? EventType.HUNT_EXPIRED : EventType.HUNT_RESOLVED;
        feed.publish(hunt.learnerId(), type, ResourceType.HUNT, hunt.id(), null, version);
        if (counted) {
            feed.publish(hunt.learnerId(), EventType.REPORT_UPDATED, ResourceType.REPORT, hunt.learnerId(), null,
                    null);
        }
        return version;
    }

    /** docs/modules/reports-and-classes.md: the result each outcome gives. */
    static LearnerResults.Result result(String outcome) {
        return switch (outcome) {
            case "SPOTTED_AND_FIXED" -> LearnerResults.Result.MASTERED;
            case "SPOTTED_NOT_FIXED" -> LearnerResults.Result.DETECTED_NOT_CORRECTED;
            case "MISSED", "ABANDONED" -> LearnerResults.Result.BLIND_SPOT;
            default -> throw new IllegalArgumentException("Unknown outcome " + outcome);
        };
    }

    /** Outcome when the turn budget runs out (docs/05 section 2, Budget). */
    static String budgetOutcome(String status) {
        return "CORRECTING".equals(status) ? "SPOTTED_NOT_FIXED" : "MISSED";
    }
}
