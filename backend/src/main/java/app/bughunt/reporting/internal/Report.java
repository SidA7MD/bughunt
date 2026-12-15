package app.bughunt.reporting.internal;

import app.bughunt.catalog.Misconceptions;
import java.time.Instant;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * The learner's gap report (docs/modules/reports-and-classes.md section 2), built from
 * {@code reporting.learner_misconception_results}: one row per misconception met in a resolved PRACTICE or CLASS hunt,
 * written at resolution. A misconception never met has no row, so it can never be listed.
 */
@Component
class Report {

    static final int MAX_RECOMMENDED = 10;

    private final JdbcClient jdbc;
    private final Misconceptions misconceptions;

    Report(JdbcClient jdbc, Misconceptions misconceptions) {
        this.jdbc = jdbc;
        this.misconceptions = misconceptions;
    }

    /** {@code LearnerReport} without {@code generatedAt}; {@code subjectId} null for every subject. */
    Body of(UUID learnerId, UUID subjectId) {
        List<Row> rows = rows(learnerId);
        Map<UUID, Misconceptions.Summary> summaries =
                misconceptions.summaries(rows.stream().map(Row::misconceptionId).toList());
        Map<UUID, Misconceptions.TopicSummary> topics =
                misconceptions.topics(summaries.values().stream().map(Misconceptions.Summary::topicId).toList());
        List<MisconceptionResult> items = new ArrayList<>();
        for (Row row : rows) {
            Misconceptions.Summary summary = summaries.get(row.misconceptionId());
            Misconceptions.TopicSummary topic = summary == null ? null : topics.get(summary.topicId());
            if (topic == null || (subjectId != null && !subjectId.equals(topic.subjectId()))) {
                continue;
            }
            items.add(new MisconceptionResult(row.misconceptionId(), summary.title(), topic, summary.conceptTags(),
                    row.result(), row.timesPlayed(), time(row.lastPlayedAt())));
        }
        Totals totals = new Totals(
                items.stream().mapToInt(MisconceptionResult::timesPlayed).sum(),
                count(items, "MASTERED"),
                count(items, "DETECTED_NOT_CORRECTED"),
                count(items, "BLIND_SPOT"));
        return new Body(totals, items, recommended(items, MAX_RECOMMENDED));
    }

    /** Blind spots first, then detected-not-corrected; in each group the order of the report (latest play first). */
    static List<UUID> recommended(List<MisconceptionResult> items, int limit) {
        Set<UUID> topics = new LinkedHashSet<>();
        for (String result : List.of("BLIND_SPOT", "DETECTED_NOT_CORRECTED")) {
            items.stream().filter(item -> item.result().equals(result))
                    .forEach(item -> topics.add(item.topic().id()));
        }
        return topics.stream().limit(limit).toList();
    }

    /** Latest play first, then by id: a stable order for the report and its {@code ETag}. */
    private List<Row> rows(UUID learnerId) {
        return jdbc.sql("""
                        SELECT misconception_id, best_result, times_played, last_played_at
                        FROM reporting.learner_misconception_results
                        WHERE learner_id = :learner
                        ORDER BY last_played_at DESC, misconception_id
                        """)
                .param("learner", learnerId)
                .query((rs, row) -> new Row(rs.getObject("misconception_id", UUID.class),
                        rs.getString("best_result"), rs.getInt("times_played"),
                        rs.getTimestamp("last_played_at").toInstant()))
                .list();
    }

    private static int count(List<MisconceptionResult> items, String result) {
        return (int) items.stream().filter(item -> item.result().equals(result)).count();
    }

    static String time(Instant instant) {
        return DateTimeFormatter.ISO_INSTANT.format(instant.truncatedTo(ChronoUnit.SECONDS));
    }

    private record Row(UUID misconceptionId, String result, int timesPlayed, Instant lastPlayedAt) {
    }

    /** {@code ReportTotals}. */
    record Totals(int hunts, int mastered, int detectedNotCorrected, int blindSpots) {
    }

    /** {@code MisconceptionResult}. */
    record MisconceptionResult(UUID misconceptionId, String title, Misconceptions.TopicSummary topic,
            List<String> conceptTags, String result, int timesPlayed, String lastPlayedAt) {
    }

    /** {@code LearnerReport} before its generation time: what the {@code ETag} covers. */
    record Body(Totals totals, List<MisconceptionResult> misconceptions, List<UUID> recommendedTopicIds) {
    }

    /** {@code LearnerReport}. */
    record LearnerReport(String generatedAt, Totals totals, List<MisconceptionResult> misconceptions,
            List<UUID> recommendedTopicIds) {

        static LearnerReport of(Body body, Instant now) {
            return new LearnerReport(time(now), body.totals(), body.misconceptions(), body.recommendedTopicIds());
        }
    }
}
