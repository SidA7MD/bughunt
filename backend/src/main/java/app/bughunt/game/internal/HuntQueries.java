package app.bughunt.game.internal;

import app.bughunt.identity.AccountDeleted;
import app.bughunt.platform.ApiException;
import app.bughunt.platform.ErrorCode;
import app.bughunt.platform.FieldErrorCode;
import app.bughunt.platform.FieldViolation;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.UUID;
import org.springframework.context.event.EventListener;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** Reads for the learner, always scoped to the caller: another account's hunt is NOT_FOUND. */
@Repository
class HuntQueries {

    private final JdbcClient jdbc;
    private final Hunts hunts;
    private final Turns turns;
    private final Diagnoses diagnoses;

    HuntQueries(JdbcClient jdbc, Hunts hunts, Turns turns, Diagnoses diagnoses) {
        this.jdbc = jdbc;
        this.hunts = hunts;
        this.turns = turns;
        this.diagnoses = diagnoses;
    }

    Hunts.Hunt hunt(UUID learnerId, UUID huntId) {
        return hunts.find(huntId, learnerId).orElseThrow(() -> ApiException.of(ErrorCode.NOT_FOUND));
    }

    Turns.Turn turn(UUID huntId, UUID turnId) {
        return turns.find(huntId, turnId).orElseThrow(() -> ApiException.of(ErrorCode.NOT_FOUND));
    }

    Diagnoses.Diagnosis diagnosis(UUID huntId, UUID diagnosisId) {
        return diagnoses.find(huntId, diagnosisId).orElseThrow(() -> ApiException.of(ErrorCode.NOT_FOUND));
    }

    List<Diagnoses.Diagnosis> evaluatedDiagnoses(UUID huntId) {
        return diagnoses.evaluated(huntId);
    }

    List<Turns.Turn> turnPage(UUID huntId, int afterNumber, int limit) {
        return turns.page(huntId, afterNumber, limit);
    }

    /** Most recent activity first; {@code scope} ACTIVE, RESOLVED or null for all. */
    List<Hunts.Hunt> huntPage(UUID learnerId, String scope, HuntPosition after, int limit) {
        String filter = scope == null ? "" : "ACTIVE".equals(scope)
                ? " AND status IN ('ACTIVE', 'CORRECTING')" : " AND status NOT IN ('ACTIVE', 'CORRECTING')";
        String position = after == null ? "" : " AND (last_activity_at, id) < (:afterTime, :afterId)";
        var statement = jdbc.sql("SELECT " + Hunts.COLUMNS + " FROM game.hunts WHERE learner_id = :learner" + filter
                        + position + " ORDER BY last_activity_at DESC, id DESC LIMIT :limit")
                .param("learner", learnerId)
                .param("limit", limit);
        if (after != null) {
            statement = statement.param("afterTime", Timestamp.from(after.lastActivityAt()))
                    .param("afterId", after.id());
        }
        return statement.query(Hunts::hunt).list();
    }

    /** BR-16: the learner's hunts, turns and diagnoses go with the account, in the deletion transaction. */
    @EventListener
    void on(AccountDeleted deleted) {
        jdbc.sql("DELETE FROM game.hunts WHERE learner_id = :learner").param("learner", deleted.accountId()).update();
        jdbc.sql("DELETE FROM game.daily_quotas WHERE learner_id = :learner")
                .param("learner", deleted.accountId()).update();
    }

    /** Position of a hunt in {@code listMyHunts}: its activity time to the microsecond, then its id. */
    record HuntPosition(Instant lastActivityAt, UUID id) {

        static HuntPosition of(Hunts.Hunt hunt) {
            return new HuntPosition(hunt.lastActivityAt(), hunt.id());
        }

        static HuntPosition parse(String text) {
            int separator = text.indexOf('|');
            try {
                return new HuntPosition(Instant.EPOCH.plus(Long.parseLong(text.substring(0, separator)),
                        ChronoUnit.MICROS), UUID.fromString(text.substring(separator + 1)));
            } catch (RuntimeException e) {
                throw ApiException.withErrors(ErrorCode.VALIDATION_FAILED,
                        List.of(new FieldViolation("cursor", FieldErrorCode.INVALID_FORMAT)));
            }
        }

        @Override
        public String toString() {
            return ChronoUnit.MICROS.between(Instant.EPOCH, lastActivityAt) + "|" + id;
        }
    }
}
