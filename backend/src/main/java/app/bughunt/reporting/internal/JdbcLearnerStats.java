package app.bughunt.reporting.internal;

import app.bughunt.identity.AccountDeleted;
import app.bughunt.identity.LearnerStats;
import java.util.UUID;
import org.springframework.context.event.EventListener;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;

/**
 * Counters of getMe from {@code reporting.learner_misconception_results}: the best result per misconception, written
 * when a PRACTICE or CLASS hunt resolves. TRIAL hunts never count (system design section 8).
 */
@Service
class JdbcLearnerStats implements LearnerStats {

    private final JdbcClient jdbc;

    JdbcLearnerStats(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public Counts of(UUID learnerId) {
        return jdbc.sql("""
                        SELECT COALESCE(sum(times_played), 0) AS played,
                               count(*) FILTER (WHERE best_result = 'MASTERED') AS mastered,
                               count(*) FILTER (WHERE best_result = 'DETECTED_NOT_CORRECTED') AS detected,
                               count(*) FILTER (WHERE best_result = 'BLIND_SPOT') AS blind
                        FROM reporting.learner_misconception_results
                        WHERE learner_id = :learner
                        """)
                .param("learner", learnerId)
                .query((rs, row) -> new Counts(rs.getInt("played"), rs.getInt("mastered"), rs.getInt("detected"),
                        rs.getInt("blind")))
                .single();
    }

    /** BR-16: in the deletion transaction. */
    @EventListener
    void on(AccountDeleted deleted) {
        jdbc.sql("DELETE FROM reporting.learner_misconception_results WHERE learner_id = :learner")
                .param("learner", deleted.accountId())
                .update();
    }
}
