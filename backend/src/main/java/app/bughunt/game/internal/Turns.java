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

/** Rows of {@code game.turns}. */
@Repository
class Turns {

    private static final String COLUMNS = """
            id, hunt_id, number, status, learner_message, reply_text, reply_reaction, reply_language, shows_symptom,
            failure_code, prompt_version, created_at, completed_at
            """;

    private final JdbcClient jdbc;

    Turns(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /** A new PENDING turn, numbered after every earlier turn of the hunt, failed ones included. */
    Turn insertPending(UUID id, UUID huntId, String message, Instant now) {
        return jdbc.sql("""
                        INSERT INTO game.turns (id, hunt_id, number, status, learner_message, created_at)
                        VALUES (:id, :hunt,
                                (SELECT COALESCE(max(number), 0) + 1 FROM game.turns WHERE hunt_id = :hunt),
                                'PENDING', :message, :now)
                        RETURNING
                        """ + COLUMNS)
                .param("id", id)
                .param("hunt", huntId)
                .param("message", message)
                .param("now", Timestamp.from(now))
                .query(Turns::turn)
                .single();
    }

    Optional<Turn> find(UUID huntId, UUID turnId) {
        return jdbc.sql("SELECT " + COLUMNS + " FROM game.turns WHERE id = :id AND hunt_id = :hunt")
                .param("id", turnId)
                .param("hunt", huntId)
                .query(Turns::turn)
                .optional();
    }

    Optional<Turn> lock(UUID turnId) {
        return jdbc.sql("SELECT " + COLUMNS + " FROM game.turns WHERE id = :id FOR UPDATE")
                .param("id", turnId)
                .query(Turns::turn)
                .optional();
    }

    /** Turns after {@code afterNumber}, oldest first. */
    List<Turn> page(UUID huntId, int afterNumber, int limit) {
        return jdbc.sql("SELECT " + COLUMNS + """
                         FROM game.turns WHERE hunt_id = :hunt AND number > :after ORDER BY number LIMIT :limit
                        """)
                .param("hunt", huntId)
                .param("after", afterNumber)
                .param("limit", limit)
                .query(Turns::turn)
                .list();
    }

    /** The conversation the student remembers: completed turns before this one, oldest first. */
    List<Turn> completedBefore(UUID huntId, int number) {
        return jdbc.sql("SELECT " + COLUMNS + """
                         FROM game.turns WHERE hunt_id = :hunt AND number < :number AND status = 'COMPLETED'
                         ORDER BY number
                        """)
                .param("hunt", huntId)
                .param("number", number)
                .query(Turns::turn)
                .list();
    }

    void complete(UUID turnId, String text, String reaction, String language, boolean showsSymptom,
            String promptVersion, Instant now) {
        jdbc.sql("""
                        UPDATE game.turns
                        SET status = 'COMPLETED', reply_text = :text, reply_reaction = :reaction,
                            reply_language = :language, shows_symptom = :symptom, prompt_version = :prompt,
                            completed_at = :now
                        WHERE id = :id AND status = 'PENDING'
                        """)
                .param("text", text)
                .param("reaction", reaction)
                .param("language", language)
                .param("symptom", showsSymptom)
                .param("prompt", promptVersion)
                .param("now", Timestamp.from(now))
                .param("id", turnId)
                .update();
    }

    /** @return true when the turn was still PENDING */
    boolean fail(UUID turnId, String failureCode, String promptVersion, Instant now) {
        return jdbc.sql("""
                        UPDATE game.turns
                        SET status = 'FAILED', failure_code = :code, prompt_version = :prompt, completed_at = :now
                        WHERE id = :id AND status = 'PENDING'
                        """)
                .param("code", failureCode)
                .param("prompt", promptVersion)
                .param("now", Timestamp.from(now))
                .param("id", turnId)
                .update() == 1;
    }

    private static Turn turn(ResultSet rs, int row) throws SQLException {
        Timestamp completed = rs.getTimestamp("completed_at");
        return new Turn(
                rs.getObject("id", UUID.class),
                rs.getObject("hunt_id", UUID.class),
                rs.getInt("number"),
                rs.getString("status"),
                rs.getString("learner_message"),
                rs.getString("reply_text"),
                rs.getString("reply_reaction"),
                rs.getString("reply_language"),
                rs.getString("failure_code"),
                rs.getTimestamp("created_at").toInstant(),
                completed == null ? null : completed.toInstant());
    }

    record Turn(UUID id, UUID huntId, int number, String status, String learnerMessage, String replyText,
            String replyReaction, String replyLanguage, String failureCode, Instant createdAt, Instant completedAt) {
    }
}
