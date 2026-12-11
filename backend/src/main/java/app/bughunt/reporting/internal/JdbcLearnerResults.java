package app.bughunt.reporting.internal;

import app.bughunt.reporting.LearnerResults;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/** Upsert of {@code reporting.learner_misconception_results}, keeping the best result. */
@Service
class JdbcLearnerResults implements LearnerResults {

    private final JdbcClient jdbc;

    JdbcLearnerResults(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public void record(UUID learnerId, UUID misconceptionId, Result result, Instant playedAt) {
        if (!TransactionSynchronizationManager.isActualTransactionActive()) {
            throw new IllegalStateException("LearnerResults.record must run in the resolution transaction");
        }
        jdbc.sql("""
                        INSERT INTO reporting.learner_misconception_results
                            (learner_id, misconception_id, best_result, times_played, last_played_at)
                        VALUES (:learner, :misconception, :result, 1, :at)
                        ON CONFLICT (learner_id, misconception_id) DO UPDATE SET
                            best_result = CASE
                                WHEN array_position(ARRAY['MASTERED', 'DETECTED_NOT_CORRECTED', 'BLIND_SPOT'],
                                                    EXCLUDED.best_result)
                                     < array_position(ARRAY['MASTERED', 'DETECTED_NOT_CORRECTED', 'BLIND_SPOT'],
                                                      learner_misconception_results.best_result)
                                THEN EXCLUDED.best_result
                                ELSE learner_misconception_results.best_result
                            END,
                            times_played = learner_misconception_results.times_played + 1,
                            last_played_at = GREATEST(learner_misconception_results.last_played_at,
                                                      EXCLUDED.last_played_at)
                        """)
                .param("learner", learnerId)
                .param("misconception", misconceptionId)
                .param("result", result.name())
                .param("at", Timestamp.from(playedAt))
                .update();
    }
}
