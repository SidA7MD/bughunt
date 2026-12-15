package app.bughunt.game.internal;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** Rows of {@code game.diagnoses}. */
@Repository
class Diagnoses {

    private static final String COLUMNS =
            "id, hunt_id, attempt_number, statement, status, verdict, feedback_code, created_at, evaluated_at";

    private final JdbcClient jdbc;

    Diagnoses(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    Diagnosis insertPending(UUID id, UUID huntId, int attemptNumber, String statement, Instant now) {
        return jdbc.sql("""
                        INSERT INTO game.diagnoses (id, hunt_id, attempt_number, statement, status, created_at)
                        VALUES (:id, :hunt, :attempt, :statement, 'PENDING', :now)
                        RETURNING
                        """ + COLUMNS)
                .param("id", id)
                .param("hunt", huntId)
                .param("attempt", attemptNumber)
                .param("statement", statement)
                .param("now", Timestamp.from(now))
                .query(Diagnoses::diagnosis)
                .single();
    }

    Optional<Diagnosis> find(UUID huntId, UUID diagnosisId) {
        return jdbc.sql("SELECT " + COLUMNS + " FROM game.diagnoses WHERE id = :id AND hunt_id = :hunt")
                .param("id", diagnosisId)
                .param("hunt", huntId)
                .query(Diagnoses::diagnosis)
                .optional();
    }

    Optional<Diagnosis> lock(UUID diagnosisId) {
        return jdbc.sql("SELECT " + COLUMNS + " FROM game.diagnoses WHERE id = :id FOR UPDATE")
                .param("id", diagnosisId)
                .query(Diagnoses::diagnosis)
                .optional();
    }

    /** Attempt number of the MATCH, or empty if the belief was never named. */
    Optional<Integer> matchedAttempt(UUID huntId) {
        return jdbc.sql("""
                        SELECT attempt_number FROM game.diagnoses
                        WHERE hunt_id = :hunt AND status = 'EVALUATED' AND verdict = 'MATCH'
                        """)
                .param("hunt", huntId)
                .query(Integer.class)
                .optional();
    }

    /** Diagnoses with a verdict, first attempt first: failed and pending ones never reach the debrief. */
    List<Diagnosis> evaluated(UUID huntId) {
        return jdbc.sql("SELECT " + COLUMNS + """
                         FROM game.diagnoses WHERE hunt_id = :hunt AND status = 'EVALUATED' ORDER BY attempt_number
                        """)
                .param("hunt", huntId)
                .query(Diagnoses::diagnosis)
                .list();
    }

    void evaluate(UUID diagnosisId, String verdict, String feedbackCode, Instant now) {
        jdbc.sql("""
                        UPDATE game.diagnoses
                        SET status = 'EVALUATED', verdict = :verdict, feedback_code = :feedback, evaluated_at = :now
                        WHERE id = :id AND status = 'PENDING'
                        """)
                .param("verdict", verdict)
                .param("feedback", feedbackCode)
                .param("now", Timestamp.from(now))
                .param("id", diagnosisId)
                .update();
    }

    /** @return true when the diagnosis was still PENDING */
    boolean fail(UUID diagnosisId, Instant now) {
        return jdbc.sql("""
                        UPDATE game.diagnoses SET status = 'FAILED', evaluated_at = :now
                        WHERE id = :id AND status = 'PENDING'
                        """)
                .param("now", Timestamp.from(now))
                .param("id", diagnosisId)
                .update() == 1;
    }

    private static Diagnosis diagnosis(ResultSet rs, int row) throws SQLException {
        Timestamp evaluated = rs.getTimestamp("evaluated_at");
        return new Diagnosis(
                rs.getObject("id", UUID.class),
                rs.getObject("hunt_id", UUID.class),
                rs.getInt("attempt_number"),
                rs.getString("statement"),
                rs.getString("status"),
                rs.getString("verdict"),
                rs.getString("feedback_code"),
                rs.getTimestamp("created_at").toInstant(),
                evaluated == null ? null : evaluated.toInstant());
    }

    record Diagnosis(UUID id, UUID huntId, int attemptNumber, String statement, String status, String verdict,
            String feedbackCode, Instant createdAt, Instant evaluatedAt) {
    }
}
