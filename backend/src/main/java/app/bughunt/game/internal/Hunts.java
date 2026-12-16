package app.bughunt.game.internal;

import java.sql.Array;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/**
 * Rows of {@code game.hunts}. Every write path locks the hunt first ({@link #lock}), the first step of the global lock
 * order (docs/04-idempotency-and-concurrency.md section 3.1).
 */
@Repository
class Hunts {

    static final String COLUMNS = """
            id, learner_id, misconception_id, topic_id, language, code_switching, difficulty, mode, class_id, status,
            outcome, persona_name, persona_avatar, turn_count, turn_limit, diagnosis_attempts_used,
            diagnosis_attempt_limit, hint_limit, hint_penalty, inactivity_minutes, pending_job_kind, pending_job_id,
            score::text AS score, symptom_turns, correction_turn, created_at, updated_at, last_activity_at, expires_at, resolved_at, version
            """;

    private final JdbcClient jdbc;

    Hunts(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /** The caller's hunt, locked for this transaction. Another account's hunt is absent, never forbidden. */
    Optional<Hunt> lock(UUID huntId, UUID learnerId) {
        return jdbc.sql("SELECT " + COLUMNS + " FROM game.hunts WHERE id = :id AND learner_id = :learner FOR UPDATE")
                .param("id", huntId)
                .param("learner", learnerId)
                .query(Hunts::hunt)
                .optional();
    }

    /** A hunt locked by id, for the worker and the expiry task. */
    Optional<Hunt> lock(UUID huntId) {
        return jdbc.sql("SELECT " + COLUMNS + " FROM game.hunts WHERE id = :id FOR UPDATE")
                .param("id", huntId)
                .query(Hunts::hunt)
                .optional();
    }

    Optional<Hunt> find(UUID huntId, UUID learnerId) {
        return jdbc.sql("SELECT " + COLUMNS + " FROM game.hunts WHERE id = :id AND learner_id = :learner")
                .param("id", huntId)
                .param("learner", learnerId)
                .query(Hunts::hunt)
                .optional();
    }

    Optional<Hunt> find(UUID huntId) {
        return jdbc.sql("SELECT " + COLUMNS + " FROM game.hunts WHERE id = :id")
                .param("id", huntId)
                .query(Hunts::hunt)
                .optional();
    }

    void insert(Hunt hunt) {
        jdbc.sql("""
                        INSERT INTO game.hunts
                            (id, learner_id, misconception_id, topic_id, language, code_switching, difficulty, mode,
                             class_id, status, persona_name, persona_avatar, turn_limit, diagnosis_attempt_limit,
                             hint_limit, hint_penalty, inactivity_minutes, created_at, updated_at, last_activity_at,
                             expires_at, version)
                        VALUES (:id, :learner, :misconception, :topic, :language, :codeSwitching, :difficulty, :mode,
                                :classId, :status, :personaName, :personaAvatar, :turnLimit, :attemptLimit,
                                :hintLimit, :hintPenalty, :inactivityMinutes, :now, :now, :now, :expiresAt, 1)
                        """)
                .param("id", hunt.id())
                .param("learner", hunt.learnerId())
                .param("misconception", hunt.misconceptionId())
                .param("topic", hunt.topicId())
                .param("language", hunt.language())
                .param("codeSwitching", hunt.codeSwitching())
                .param("difficulty", hunt.difficulty())
                .param("mode", hunt.mode())
                .param("classId", hunt.classId())
                .param("status", hunt.status())
                .param("personaName", hunt.personaName())
                .param("personaAvatar", hunt.personaAvatar())
                .param("turnLimit", hunt.turnLimit())
                .param("attemptLimit", hunt.diagnosisAttemptLimit())
                .param("hintLimit", hunt.hintLimit())
                .param("hintPenalty", hunt.hintPenalty())
                .param("inactivityMinutes", hunt.inactivityMinutes())
                .param("now", Timestamp.from(hunt.createdAt()))
                .param("expiresAt", Timestamp.from(hunt.expiresAt()))
                .update();
    }

    /**
     * A turn or diagnosis is queued: the hunt is busy and its activity and expiry move. The version stays: it grows
     * when the result is written (docs/04-idempotency-and-concurrency.md section 2.2), so a concurrent second action
     * with the same version gets HUNT_BUSY, and abandonment stays possible with the version the screen shows.
     */
    void markPending(UUID huntId, String kind, UUID jobId, Instant now, Instant expiresAt) {
        jdbc.sql("""
                        UPDATE game.hunts
                        SET pending_job_kind = :kind, pending_job_id = :job, last_activity_at = :now,
                            expires_at = :expiresAt, updated_at = :now
                        WHERE id = :id
                        """)
                .param("kind", kind)
                .param("job", jobId)
                .param("now", Timestamp.from(now))
                .param("expiresAt", Timestamp.from(expiresAt))
                .param("id", huntId)
                .update();
    }

    /** The worker wrote a result: the hunt is free again. Returns the new version. */
    int clearPending(UUID huntId, Instant now) {
        return jdbc.sql("""
                        UPDATE game.hunts
                        SET pending_job_kind = NULL, pending_job_id = NULL, updated_at = :now, version = version + 1
                        WHERE id = :id
                        RETURNING version
                        """)
                .param("now", Timestamp.from(now))
                .param("id", huntId)
                .query(Integer.class)
                .single();
    }

    /**
     * A hint was revealed: the hunt changed (its {@code hints}), so its version grows, and its activity and expiry move
     * (docs/modules/hunts.md section 3). A pending turn or diagnosis stays pending.
     */
    void recordHint(UUID huntId, Instant now, Instant expiresAt) {
        jdbc.sql("""
                        UPDATE game.hunts
                        SET last_activity_at = :now, expires_at = :expiresAt, updated_at = :now, version = version + 1
                        WHERE id = :id
                        """)
                .param("now", Timestamp.from(now))
                .param("expiresAt", Timestamp.from(expiresAt))
                .param("id", huntId)
                .update();
    }

    void countCompletedTurn(UUID huntId, int turnNumber, boolean showsSymptom) {
        jdbc.sql("""
                        UPDATE game.hunts
                        SET turn_count = turn_count + 1,
                            symptom_turns = CASE WHEN :symptom THEN array_append(symptom_turns, :number)
                                                 ELSE symptom_turns END
                        WHERE id = :id
                        """)
                .param("symptom", showsSymptom)
                .param("number", turnNumber)
                .param("id", huntId)
                .update();
    }

    void countEvaluatedAttempt(UUID huntId) {
        jdbc.sql("UPDATE game.hunts SET diagnosis_attempts_used = diagnosis_attempts_used + 1 WHERE id = :id")
                .param("id", huntId)
                .update();
    }

    void startCorrecting(UUID huntId) {
        jdbc.sql("UPDATE game.hunts SET status = 'CORRECTING' WHERE id = :id AND status = 'ACTIVE'")
                .param("id", huntId)
                .update();
    }

    void setCorrectionTurn(UUID huntId, int turnNumber) {
        jdbc.sql("UPDATE game.hunts SET correction_turn = :number WHERE id = :id")
                .param("number", turnNumber)
                .param("id", huntId)
                .update();
    }

    void resolve(UUID huntId, String status, String outcome, String scoreJson, Instant now) {
        jdbc.sql("""
                        UPDATE game.hunts
                        SET status = :status, outcome = :outcome, score = :score::jsonb, resolved_at = :now,
                            pending_job_kind = NULL, pending_job_id = NULL, updated_at = :now, version = version + 1
                        WHERE id = :id AND status IN ('ACTIVE', 'CORRECTING')
                        """)
                .param("status", status)
                .param("outcome", outcome)
                .param("score", scoreJson)
                .param("now", Timestamp.from(now))
                .param("id", huntId)
                .update();
    }

    int countUnresolved(UUID learnerId) {
        return jdbc.sql("SELECT count(*) FROM game.hunts WHERE learner_id = :learner AND status IN ('ACTIVE', 'CORRECTING')")
                .param("learner", learnerId)
                .query(Integer.class)
                .single();
    }

    /** When the learner last played each misconception, to prefer new ones and then the oldest (docs/05 section 9). */
    List<LastPlayed> lastPlayed(UUID learnerId, List<UUID> misconceptionIds) {
        if (misconceptionIds.isEmpty()) {
            return List.of();
        }
        return jdbc.sql("""
                        SELECT misconception_id, max(created_at) AS last
                        FROM game.hunts
                        WHERE learner_id = :learner AND misconception_id IN (:ids)
                        GROUP BY misconception_id
                        """)
                .param("learner", learnerId)
                .param("ids", misconceptionIds)
                .query((rs, row) -> new LastPlayed(rs.getObject("misconception_id", UUID.class),
                        rs.getTimestamp("last").toInstant()))
                .list();
    }

    static Hunt hunt(ResultSet rs, int row) throws SQLException {
        return new Hunt(
                rs.getObject("id", UUID.class),
                rs.getObject("learner_id", UUID.class),
                rs.getObject("misconception_id", UUID.class),
                rs.getObject("topic_id", UUID.class),
                rs.getString("language"),
                rs.getBoolean("code_switching"),
                rs.getString("difficulty"),
                rs.getString("mode"),
                rs.getObject("class_id", UUID.class),
                rs.getString("status"),
                rs.getString("outcome"),
                rs.getString("persona_name"),
                rs.getString("persona_avatar"),
                rs.getInt("turn_count"),
                rs.getInt("turn_limit"),
                rs.getInt("diagnosis_attempts_used"),
                rs.getInt("diagnosis_attempt_limit"),
                rs.getInt("hint_limit"),
                rs.getInt("hint_penalty"),
                rs.getInt("inactivity_minutes"),
                rs.getString("pending_job_kind"),
                rs.getObject("pending_job_id", UUID.class),
                rs.getString("score"),
                integers(rs.getArray("symptom_turns")),
                (Integer) rs.getObject("correction_turn"),
                instant(rs.getTimestamp("created_at")),
                instant(rs.getTimestamp("updated_at")),
                instant(rs.getTimestamp("last_activity_at")),
                instant(rs.getTimestamp("expires_at")),
                instant(rs.getTimestamp("resolved_at")),
                rs.getInt("version"));
    }

    private static List<Integer> integers(Array array) throws SQLException {
        return Arrays.stream((Integer[]) array.getArray()).toList();
    }

    private static Instant instant(Timestamp timestamp) {
        return timestamp == null ? null : timestamp.toInstant();
    }

    record LastPlayed(UUID misconceptionId, Instant at) {
    }

    /** One row of {@code game.hunts}; {@code score} is the stored {@code HuntScore} JSON or null. */
    record Hunt(UUID id, UUID learnerId, UUID misconceptionId, UUID topicId, String language, boolean codeSwitching,
            String difficulty, String mode, UUID classId, String status, String outcome, String personaName,
            String personaAvatar, int turnCount, int turnLimit, int diagnosisAttemptsUsed, int diagnosisAttemptLimit,
            int hintLimit, int hintPenalty, int inactivityMinutes, String pendingJobKind, UUID pendingJobId, String score,
            List<Integer> symptomTurns, Integer correctionTurn, Instant createdAt, Instant updatedAt,
            Instant lastActivityAt, Instant expiresAt, Instant resolvedAt, int version) {

        boolean resolved() {
            return !"ACTIVE".equals(status) && !"CORRECTING".equals(status);
        }

        boolean busy() {
            return pendingJobId != null;
        }
    }
}
