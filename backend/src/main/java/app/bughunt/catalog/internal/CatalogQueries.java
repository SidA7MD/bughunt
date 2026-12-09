package app.bughunt.catalog.internal;

import java.sql.Array;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/**
 * Catalogue reads. Never returns a misconception: only which difficulties and languages have at least one
 * published misconception, because a title would give the answer away.
 */
@Repository
class CatalogQueries {

    private final JdbcClient jdbc;

    CatalogQueries(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /** Active subjects, alphabetical in English (contract, {@code SubjectList}). */
    List<SubjectView> activeSubjects() {
        return jdbc.sql("""
                        SELECT s.id, s.names ->> 'ar' AS ar, s.names ->> 'fr' AS fr, s.names ->> 'en' AS en, s.icon,
                               (SELECT count(*) FROM catalog.topics t WHERE t.subject_id = s.id AND t.active) AS topic_count
                        FROM catalog.subjects s
                        WHERE s.active
                        ORDER BY s.names ->> 'en', s.id
                        """)
                .query((rs, row) -> new SubjectView(
                        rs.getObject("id", UUID.class), names(rs), rs.getString("icon"), rs.getInt("topic_count")))
                .list();
    }

    boolean isActiveSubject(UUID subjectId) {
        return jdbc.sql("SELECT EXISTS (SELECT 1 FROM catalog.subjects WHERE id = :id AND active)")
                .param("id", subjectId)
                .query(Boolean.class)
                .single();
    }

    /**
     * Active topics of a subject, alphabetical in English. Difficulties in EASY, MEDIUM, HARD order and languages in
     * ar, fr, en order, each listed only when a published misconception exists for it.
     */
    List<TopicView> activeTopics(UUID subjectId) {
        return jdbc.sql("""
                        SELECT t.id, t.subject_id, t.names ->> 'ar' AS ar, t.names ->> 'fr' AS fr, t.names ->> 'en' AS en,
                               ARRAY(SELECT d FROM unnest(ARRAY['EASY', 'MEDIUM', 'HARD']) WITH ORDINALITY AS o (d, n)
                                     WHERE EXISTS (SELECT 1 FROM catalog.misconceptions m
                                                   WHERE m.topic_id = t.id AND m.status = 'PUBLISHED' AND m.difficulty = o.d)
                                     ORDER BY o.n) AS difficulties,
                               ARRAY(SELECT l FROM unnest(ARRAY['ar', 'fr', 'en']) WITH ORDINALITY AS o (l, n)
                                     WHERE EXISTS (SELECT 1 FROM catalog.misconceptions m
                                                   WHERE m.topic_id = t.id AND m.status = 'PUBLISHED' AND m.language = o.l)
                                     ORDER BY o.n) AS languages
                        FROM catalog.topics t
                        WHERE t.subject_id = :subjectId AND t.active
                        ORDER BY t.names ->> 'en', t.id
                        """)
                .param("subjectId", subjectId)
                .query((rs, row) -> new TopicView(
                        rs.getObject("id", UUID.class),
                        rs.getObject("subject_id", UUID.class),
                        names(rs),
                        strings(rs.getArray("difficulties")),
                        strings(rs.getArray("languages"))))
                .list();
    }

    private static LocalizedText names(ResultSet rs) throws SQLException {
        return new LocalizedText(rs.getString("ar"), rs.getString("fr"), rs.getString("en"));
    }

    private static List<String> strings(Array array) throws SQLException {
        return Arrays.stream((Object[]) array.getArray()).map(String.class::cast).toList();
    }

    /** {@code LocalizedText} of the contract. */
    record LocalizedText(String ar, String fr, String en) {
    }

    /** {@code Subject} of the contract. */
    record SubjectView(UUID id, LocalizedText names, String icon, int topicCount) {
    }

    /** {@code Topic} of the contract. */
    record TopicView(UUID id, UUID subjectId, LocalizedText names, List<String> availableDifficulties,
            List<String> availableLanguages) {
    }
}
