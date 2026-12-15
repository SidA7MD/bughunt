package app.bughunt.game.internal;

import app.bughunt.catalog.MisconceptionDeleted;
import app.bughunt.classes.ClassHunts;
import java.util.Collection;
import java.util.List;
import java.util.UUID;
import org.springframework.context.event.EventListener;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/** What the Classes and Catalog modules need from the hunts, without reading the game schema themselves. */
@Component
class JdbcClassHunts implements ClassHunts {

    private final JdbcClient jdbc;

    JdbcClassHunts(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public List<Play> resolved(UUID classId, Collection<UUID> learnerIds) {
        if (learnerIds.isEmpty()) {
            return List.of();
        }
        return jdbc.sql("""
                        SELECT learner_id, misconception_id, outcome FROM game.hunts
                        WHERE class_id = :class AND mode = 'CLASS' AND learner_id IN (:learners)
                          AND status IN ('SOLVED', 'REVEALED', 'EXPIRED')
                        """)
                .param("class", classId)
                .param("learners", learnerIds.stream().distinct().toList())
                .query((rs, row) -> new Play(rs.getObject("learner_id", UUID.class),
                        rs.getObject("misconception_id", UUID.class), rs.getString("outcome")))
                .list();
    }

    /**
     * A deleted draft was only ever played in its author's trial hunts (only PUBLISHED misconceptions are drawn): they
     * go with it, in the same transaction, since nothing could show them any more.
     */
    @EventListener
    void on(MisconceptionDeleted deleted) {
        jdbc.sql("DELETE FROM game.hunts WHERE misconception_id = :id AND mode = 'TRIAL'")
                .param("id", deleted.misconceptionId())
                .update();
    }
}
