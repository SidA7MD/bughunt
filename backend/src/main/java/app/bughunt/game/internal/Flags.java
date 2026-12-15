package app.bughunt.game.internal;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** Rows of {@code game.turn_flags}: a learner's report of a bad reply, one per learner and turn. */
@Repository
class Flags {

    private final JdbcClient jdbc;

    Flags(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /**
     * Records the report unless this learner already reported this turn. The unique key decides, so two reports sent
     * at once with different keys give one row.
     *
     * @return false when the turn was already reported by this learner
     */
    boolean insert(Flag flag) {
        return jdbc.sql("""
                        INSERT INTO game.turn_flags (id, turn_id, reporter_id, reason, comment, created_at)
                        VALUES (:id, :turn, :reporter, :reason, :comment, :at)
                        ON CONFLICT (turn_id, reporter_id) DO NOTHING
                        """)
                .param("id", flag.id())
                .param("turn", flag.turnId())
                .param("reporter", flag.reporterId())
                .param("reason", flag.reason())
                .param("comment", flag.comment())
                .param("at", Timestamp.from(flag.createdAt()))
                .update() == 1;
    }

    record Flag(UUID id, UUID turnId, UUID reporterId, String reason, String comment, Instant createdAt) {
    }
}
