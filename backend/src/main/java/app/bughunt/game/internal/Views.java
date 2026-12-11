package app.bughunt.game.internal;

import app.bughunt.catalog.Misconceptions;
import java.time.Instant;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

/**
 * Response bodies of the Hunts operations, named after the contract schemas.
 *
 * <p>BR-02 lives here: {@code misconception} and {@code score} are filled only for a resolved hunt. Nothing else in a
 * hunt, turn or diagnosis response comes from the misconception.
 */
@Component
class Views {

    private final Misconceptions misconceptions;
    private final JsonMapper json;

    Views(Misconceptions misconceptions, JsonMapper json) {
        this.misconceptions = misconceptions;
        this.json = json;
    }

    /** RFC 3339 in UTC to the second, as every date of the contract. */
    static String time(Instant instant) {
        return instant == null ? null : DateTimeFormatter.ISO_INSTANT.format(instant.truncatedTo(ChronoUnit.SECONDS));
    }

    Hunt hunt(Hunts.Hunt row) {
        Misconceptions.TopicSummary topic = topics(List.of(row.topicId())).get(row.topicId());
        Revealed revealed = null;
        Scoring.Score score = null;
        if (row.resolved()) {
            Misconceptions.Misconception m = misconceptions.find(row.misconceptionId()).orElseThrow();
            revealed = new Revealed(m.id(), m.title(), m.wrongBelief(), m.correctConception(), m.whyTempting(),
                    m.conceptTags(), m.language(), new Source(m.sourceKind(), m.courseLabel()));
            score = json.readValue(row.score(), Scoring.Score.class);
        }
        return new Hunt(row.id(), topic, row.language(), row.codeSwitching(), row.difficulty(), row.mode(),
                row.classId(), row.status(), new Persona(row.personaName(), row.personaAvatar()), row.turnCount(),
                row.turnLimit(), row.diagnosisAttemptsUsed(), row.diagnosisAttemptLimit(), List.of(), row.hintLimit(),
                "TURN".equals(row.pendingJobKind()) ? row.pendingJobId() : null,
                "DIAGNOSIS".equals(row.pendingJobKind()) ? row.pendingJobId() : null,
                allowedActions(row), row.outcome(), score, revealed, time(row.createdAt()), time(row.updatedAt()),
                time(row.lastActivityAt()), row.resolved() ? null : time(row.expiresAt()), time(row.resolvedAt()),
                row.version());
    }

    List<HuntSummary> summaries(List<Hunts.Hunt> rows) {
        Map<UUID, Misconceptions.TopicSummary> topics = topics(rows.stream().map(Hunts.Hunt::topicId).toList());
        List<HuntSummary> out = new ArrayList<>();
        for (Hunts.Hunt row : rows) {
            Integer points = row.resolved() ? json.readValue(row.score(), Scoring.Score.class).points() : null;
            out.add(new HuntSummary(row.id(), topics.get(row.topicId()), row.language(), row.difficulty(), row.mode(),
                    row.status(), row.outcome(), row.turnCount(), points, time(row.lastActivityAt()),
                    time(row.resolvedAt())));
        }
        return out;
    }

    static Turn turn(Turns.Turn row) {
        Reply reply = "COMPLETED".equals(row.status())
                ? new Reply(row.replyText(), row.replyReaction(), row.replyLanguage()) : null;
        return new Turn(row.id(), row.huntId(), row.number(), row.status(), row.learnerMessage(), reply,
                row.failureCode(), time(row.createdAt()), time(row.completedAt()));
    }

    static Diagnosis diagnosis(Diagnoses.Diagnosis row) {
        return new Diagnosis(row.id(), row.huntId(), row.attemptNumber(), row.status(), row.statement(), row.verdict(),
                row.feedbackCode(), time(row.createdAt()), time(row.evaluatedAt()));
    }

    /**
     * Actions allowed now (docs/modules/hunts.md section 3). REQUEST_HINT joins with createHint in phase 4; until
     * then the server cannot serve it, so it is never offered.
     */
    static List<String> allowedActions(Hunts.Hunt row) {
        if (row.resolved()) {
            return List.of();
        }
        if (row.busy()) {
            return List.of("ABANDON");
        }
        if ("CORRECTING".equals(row.status())) {
            return List.of("SEND_TURN", "ABANDON");
        }
        return List.of("SEND_TURN", "SUBMIT_DIAGNOSIS", "ABANDON");
    }

    private Map<UUID, Misconceptions.TopicSummary> topics(Collection<UUID> ids) {
        return misconceptions.topics(ids);
    }

    record Persona(String displayName, String avatarKey) {
    }

    record Source(String kind, String courseLabel) {
    }

    /** {@code RevealedMisconception}: only for a resolved hunt. */
    record Revealed(UUID id, String title, String wrongBelief, String correctConception, String whyTempting,
            List<String> conceptTags, String language, Source source) {
    }

    record Hunt(UUID id, Misconceptions.TopicSummary topic, String language, boolean codeSwitching, String difficulty,
            String mode, UUID classId, String status, Persona student, int turnCount, int turnLimit,
            int diagnosisAttemptsUsed, int diagnosisAttemptLimit, List<Object> hints, int hintLimit,
            UUID pendingTurnId, UUID pendingDiagnosisId, List<String> allowedActions, String outcome,
            Scoring.Score score, Revealed misconception, String createdAt, String updatedAt, String lastActivityAt,
            String expiresAt, String resolvedAt, int version) {
    }

    record HuntSummary(UUID id, Misconceptions.TopicSummary topic, String language, String difficulty, String mode,
            String status, String outcome, int turnCount, Integer points, String lastActivityAt, String resolvedAt) {
    }

    record Reply(String text, String reaction, String language) {
    }

    record Turn(UUID id, UUID huntId, int number, String status, String learnerMessage, Reply studentReply,
            String failureCode, String createdAt, String completedAt) {
    }

    record Diagnosis(UUID id, UUID huntId, int attemptNumber, String status, String statement, String verdict,
            String feedbackCode, String createdAt, String evaluatedAt) {
    }

    record Page<T>(List<T> items, String nextCursor) {
    }
}
