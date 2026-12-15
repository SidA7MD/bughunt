package app.bughunt.catalog.internal;

import app.bughunt.catalog.Misconceptions;
import java.sql.Array;
import java.sql.SQLException;
import java.util.Arrays;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** Reads of {@code catalog.misconceptions} for the Game module. */
@Repository
class JdbcMisconceptions implements Misconceptions {

    private final JdbcClient jdbc;

    JdbcMisconceptions(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public List<UUID> drawable(UUID topicId, String language, String difficulty) {
        return jdbc.sql("""
                        SELECT m.id
                        FROM catalog.misconceptions m
                        JOIN catalog.topics t ON t.id = m.topic_id AND t.active
                        JOIN catalog.subjects s ON s.id = t.subject_id AND s.active
                        WHERE m.topic_id = :topic AND m.language = :language AND m.difficulty = :difficulty
                          AND m.status = 'PUBLISHED'
                        ORDER BY m.id
                        """)
                .param("topic", topicId)
                .param("language", language)
                .param("difficulty", difficulty)
                .query(UUID.class)
                .list();
    }

    @Override
    public Optional<Misconception> find(UUID misconceptionId) {
        List<Hint> hints = jdbc.sql("""
                        SELECT level, text FROM catalog.misconception_hints
                        WHERE misconception_id = :id ORDER BY level
                        """)
                .param("id", misconceptionId)
                .query((rs, row) -> new Hint(rs.getInt("level"), rs.getString("text")))
                .list();
        return jdbc.sql("""
                        SELECT id, topic_id, language, difficulty, title, wrong_belief, correct_conception, why_tempting,
                               symptoms, concept_tags, source_kind, course_label, status, author_id
                        FROM catalog.misconceptions
                        WHERE id = :id
                        """)
                .param("id", misconceptionId)
                .query((rs, row) -> new Misconception(
                        rs.getObject("id", UUID.class),
                        rs.getObject("topic_id", UUID.class),
                        rs.getString("language"),
                        rs.getString("difficulty"),
                        rs.getString("title"),
                        rs.getString("wrong_belief"),
                        rs.getString("correct_conception"),
                        rs.getString("why_tempting"),
                        strings(rs.getArray("symptoms")),
                        strings(rs.getArray("concept_tags")),
                        rs.getString("source_kind"),
                        rs.getString("course_label"),
                        hints,
                        rs.getString("status"),
                        rs.getObject("author_id", UUID.class)))
                .optional();
    }

    @Override
    public Map<UUID, TopicSummary> topics(Collection<UUID> topicIds) {
        if (topicIds.isEmpty()) {
            return Map.of();
        }
        return jdbc.sql("""
                        SELECT id, subject_id, names ->> 'ar' AS ar, names ->> 'fr' AS fr, names ->> 'en' AS en
                        FROM catalog.topics
                        WHERE id IN (:ids)
                        """)
                .param("ids", topicIds.stream().distinct().toList())
                .query((rs, row) -> new TopicSummary(
                        rs.getObject("id", UUID.class),
                        rs.getObject("subject_id", UUID.class),
                        new LocalizedText(rs.getString("ar"), rs.getString("fr"), rs.getString("en"))))
                .list()
                .stream()
                .collect(Collectors.toMap(TopicSummary::id, Function.identity()));
    }

    @Override
    public Map<UUID, Summary> summaries(Collection<UUID> misconceptionIds) {
        if (misconceptionIds.isEmpty()) {
            return Map.of();
        }
        return jdbc.sql("""
                        SELECT id, topic_id, title, concept_tags
                        FROM catalog.misconceptions
                        WHERE id IN (:ids)
                        """)
                .param("ids", misconceptionIds.stream().distinct().toList())
                .query((rs, row) -> new Summary(
                        rs.getObject("id", UUID.class),
                        rs.getObject("topic_id", UUID.class),
                        rs.getString("title"),
                        strings(rs.getArray("concept_tags"))))
                .list()
                .stream()
                .collect(Collectors.toMap(Summary::id, Function.identity()));
    }

    private static List<String> strings(Array array) throws SQLException {
        return Arrays.stream((Object[]) array.getArray()).map(String.class::cast).toList();
    }
}
