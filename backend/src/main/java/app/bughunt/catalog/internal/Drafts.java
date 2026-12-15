package app.bughunt.catalog.internal;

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
 * An instructor's misconceptions in {@code catalog.misconceptions} and {@code catalog.misconception_hints}. Every read
 * is scoped to the author in SQL: another instructor's misconception is absent, never forbidden.
 */
@Repository
class Drafts {

    private static final String COLUMNS = """
            id, topic_id, language, difficulty, title, wrong_belief, correct_conception, why_tempting, symptoms,
            concept_tags, source_kind, course_label, status, rejection_reason, review_comment, author_id, created_at,
            updated_at, published_at, version
            """;

    private final JdbcClient jdbc;

    Drafts(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    Optional<Draft> find(UUID id, UUID authorId) {
        return jdbc.sql("SELECT " + COLUMNS + " FROM catalog.misconceptions WHERE id = :id AND author_id = :author")
                .param("id", id)
                .param("author", authorId)
                .query(this::draft)
                .optional();
    }

    /** The author's misconception, locked until the transaction ends. */
    Optional<Draft> lock(UUID id, UUID authorId) {
        return jdbc.sql("SELECT " + COLUMNS
                        + " FROM catalog.misconceptions WHERE id = :id AND author_id = :author FOR UPDATE")
                .param("id", id)
                .param("author", authorId)
                .query(this::draft)
                .optional();
    }

    /** Most recently updated first; {@code status} null for every status. */
    List<Draft> page(UUID authorId, String status, Position after, int limit) {
        String filter = status == null ? "" : " AND status = :status";
        String position = after == null ? "" : " AND (updated_at, id) < (:afterTime, :afterId)";
        var statement = jdbc.sql("SELECT " + COLUMNS + " FROM catalog.misconceptions WHERE author_id = :author"
                        + filter + position + " ORDER BY updated_at DESC, id DESC LIMIT :limit")
                .param("author", authorId)
                .param("limit", limit);
        if (status != null) {
            statement = statement.param("status", status);
        }
        if (after != null) {
            statement = statement.param("afterTime", Timestamp.from(after.updatedAt())).param("afterId", after.id());
        }
        return statement.query(this::draft).list();
    }

    void insert(Draft draft) {
        jdbc.sql("""
                        INSERT INTO catalog.misconceptions
                            (id, topic_id, language, difficulty, title, wrong_belief, correct_conception, why_tempting,
                             symptoms, concept_tags, source_kind, course_label, status, author_id, created_at,
                             updated_at, version)
                        VALUES (:id, :topic, :language, :difficulty, :title, :belief, :correct, :tempting,
                                :symptoms, :tags, 'COURSE', :courseLabel, 'DRAFT', :author, :now, :now, 1)
                        """)
                .param("id", draft.id())
                .param("topic", draft.topicId())
                .param("language", draft.language())
                .param("difficulty", draft.difficulty())
                .param("title", draft.title())
                .param("belief", draft.wrongBelief())
                .param("correct", draft.correctConception())
                .param("tempting", draft.whyTempting())
                .param("symptoms", draft.symptoms().toArray(String[]::new))
                .param("tags", draft.conceptTags().toArray(String[]::new))
                .param("courseLabel", draft.courseLabel())
                .param("author", draft.authorId())
                .param("now", Timestamp.from(draft.createdAt()))
                .update();
        replaceHints(draft.id(), draft.hints());
    }

    /** The authored content and the status; the version grows. */
    void update(Draft draft, Instant now) {
        jdbc.sql("""
                        UPDATE catalog.misconceptions
                        SET topic_id = :topic, difficulty = :difficulty, title = :title, wrong_belief = :belief,
                            correct_conception = :correct, why_tempting = :tempting, symptoms = :symptoms,
                            concept_tags = :tags, course_label = :courseLabel, status = :status, updated_at = :now,
                            version = version + 1
                        WHERE id = :id
                        """)
                .param("topic", draft.topicId())
                .param("difficulty", draft.difficulty())
                .param("title", draft.title())
                .param("belief", draft.wrongBelief())
                .param("correct", draft.correctConception())
                .param("tempting", draft.whyTempting())
                .param("symptoms", draft.symptoms().toArray(String[]::new))
                .param("tags", draft.conceptTags().toArray(String[]::new))
                .param("courseLabel", draft.courseLabel())
                .param("status", draft.status())
                .param("now", Timestamp.from(now))
                .param("id", draft.id())
                .update();
        replaceHints(draft.id(), draft.hints());
    }

    void setStatus(UUID id, String status, Instant now) {
        jdbc.sql("""
                        UPDATE catalog.misconceptions SET status = :status, updated_at = :now, version = version + 1
                        WHERE id = :id
                        """)
                .param("status", status)
                .param("now", Timestamp.from(now))
                .param("id", id)
                .update();
    }

    /** DRAFT to IN_REVIEW: the previous rejection and its comment end with the new submission. */
    void submit(UUID id, Instant now) {
        jdbc.sql("""
                        UPDATE catalog.misconceptions
                        SET status = 'IN_REVIEW', rejection_reason = NULL, review_comment = NULL, updated_at = :now,
                            version = version + 1
                        WHERE id = :id
                        """)
                .param("now", Timestamp.from(now))
                .param("id", id)
                .update();
    }

    /** Any author's misconception, locked until the transaction ends: for the review. */
    Optional<Draft> lockForReview(UUID id) {
        return jdbc.sql("SELECT " + COLUMNS + " FROM catalog.misconceptions WHERE id = :id FOR UPDATE")
                .param("id", id)
                .query(this::draft)
                .optional();
    }

    Optional<Draft> findForReview(UUID id) {
        return jdbc.sql("SELECT " + COLUMNS + " FROM catalog.misconceptions WHERE id = :id")
                .param("id", id)
                .query(this::draft)
                .optional();
    }

    /** IN_REVIEW, oldest submission first: an IN_REVIEW misconception cannot change, so its update is its submission. */
    List<Draft> reviewQueue(Position after, int limit) {
        String position = after == null ? "" : " AND (updated_at, id) > (:afterTime, :afterId)";
        var statement = jdbc.sql("SELECT " + COLUMNS + " FROM catalog.misconceptions WHERE status = 'IN_REVIEW'"
                        + position + " ORDER BY updated_at, id LIMIT :limit")
                .param("limit", limit);
        if (after != null) {
            statement = statement.param("afterTime", Timestamp.from(after.updatedAt())).param("afterId", after.id());
        }
        return statement.query(this::draft).list();
    }

    /** APPROVE publishes, REJECT records the reason; the comment is kept either way. */
    void decide(UUID id, boolean approved, String rejectionReason, String comment, Instant now) {
        jdbc.sql("""
                        UPDATE catalog.misconceptions
                        SET status = :status, rejection_reason = :rejection, review_comment = :comment,
                            published_at = CASE WHEN :approved THEN :now ELSE published_at END,
                            updated_at = :now, version = version + 1
                        WHERE id = :id
                        """)
                .param("status", approved ? "PUBLISHED" : "REJECTED")
                .param("rejection", rejectionReason)
                .param("comment", comment)
                .param("approved", approved)
                .param("now", Timestamp.from(now))
                .param("id", id)
                .update();
    }

    void delete(UUID id) {
        jdbc.sql("DELETE FROM catalog.misconceptions WHERE id = :id").param("id", id).update();
    }

    private void replaceHints(UUID id, List<Hint> hints) {
        jdbc.sql("DELETE FROM catalog.misconception_hints WHERE misconception_id = :id").param("id", id).update();
        for (Hint hint : hints) {
            jdbc.sql("""
                            INSERT INTO catalog.misconception_hints (misconception_id, level, text)
                            VALUES (:id, :level, :text)
                            """)
                    .param("id", id)
                    .param("level", hint.level())
                    .param("text", hint.text())
                    .update();
        }
    }

    private List<Hint> hints(UUID id) {
        return jdbc.sql("SELECT level, text FROM catalog.misconception_hints WHERE misconception_id = :id ORDER BY level")
                .param("id", id)
                .query((rs, row) -> new Hint(rs.getInt("level"), rs.getString("text")))
                .list();
    }

    private Draft draft(ResultSet rs, int row) throws SQLException {
        UUID id = rs.getObject("id", UUID.class);
        Timestamp published = rs.getTimestamp("published_at");
        return new Draft(
                id,
                rs.getObject("topic_id", UUID.class),
                rs.getString("language"),
                rs.getString("difficulty"),
                rs.getString("title"),
                rs.getString("wrong_belief"),
                rs.getString("correct_conception"),
                rs.getString("why_tempting"),
                strings(rs.getArray("symptoms")),
                hints(id),
                strings(rs.getArray("concept_tags")),
                rs.getString("source_kind"),
                rs.getString("course_label"),
                rs.getString("status"),
                rs.getString("rejection_reason"),
                rs.getString("review_comment"),
                rs.getObject("author_id", UUID.class),
                rs.getTimestamp("created_at").toInstant(),
                rs.getTimestamp("updated_at").toInstant(),
                published == null ? null : published.toInstant(),
                rs.getInt("version"));
    }

    private static List<String> strings(Array array) throws SQLException {
        return Arrays.stream((Object[]) array.getArray()).map(String.class::cast).toList();
    }

    record Hint(int level, String text) {
    }

    /** One misconception as its author sees it. */
    record Draft(UUID id, UUID topicId, String language, String difficulty, String title, String wrongBelief,
            String correctConception, String whyTempting, List<String> symptoms, List<Hint> hints,
            List<String> conceptTags, String sourceKind, String courseLabel, String status, String rejectionReason,
            String reviewComment, UUID authorId, Instant createdAt, Instant updatedAt, Instant publishedAt,
            int version) {

        Draft {
            symptoms = List.copyOf(symptoms);
            hints = List.copyOf(hints);
            conceptTags = List.copyOf(conceptTags);
        }

        boolean editable() {
            return "DRAFT".equals(status) || "REJECTED".equals(status);
        }
    }

    /** Position in {@code listMyMisconceptions}: update time to the microsecond, then id. */
    record Position(Instant updatedAt, UUID id) {
    }
}
