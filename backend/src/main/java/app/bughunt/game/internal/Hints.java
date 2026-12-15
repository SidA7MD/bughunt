package app.bughunt.game.internal;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** Rows of {@code game.hunt_hints}: the hints a hunt revealed, one per level. */
@Repository
class Hints {

    private final JdbcClient jdbc;

    Hints(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /** Hints revealed, level 1 first. */
    List<Revealed> of(UUID huntId) {
        return jdbc.sql("""
                        SELECT id, level, points_cost, created_at FROM game.hunt_hints
                        WHERE hunt_id = :hunt ORDER BY level
                        """)
                .param("hunt", huntId)
                .query((rs, row) -> new Revealed(rs.getObject("id", UUID.class), rs.getInt("level"),
                        rs.getInt("points_cost"), rs.getTimestamp("created_at").toInstant()))
                .list();
    }

    int count(UUID huntId) {
        return jdbc.sql("SELECT count(*) FROM game.hunt_hints WHERE hunt_id = :hunt")
                .param("hunt", huntId)
                .query(Integer.class)
                .single();
    }

    void insert(UUID huntId, Revealed hint) {
        jdbc.sql("""
                        INSERT INTO game.hunt_hints (hunt_id, level, id, points_cost, created_at)
                        VALUES (:hunt, :level, :id, :cost, :at)
                        """)
                .param("hunt", huntId)
                .param("level", hint.level())
                .param("id", hint.id())
                .param("cost", hint.pointsCost())
                .param("at", Timestamp.from(hint.createdAt()))
                .update();
    }

    record Revealed(UUID id, int level, int pointsCost, Instant createdAt) {
    }
}
