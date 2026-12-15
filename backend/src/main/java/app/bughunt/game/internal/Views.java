package app.bughunt.game.internal;

import app.bughunt.catalog.Misconceptions;
import java.time.Instant;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

/**
 * Response bodies of the Hunts operations, named after the contract schemas.
 *
 * <p>BR-02 lives here: {@code misconception}, {@code score} and the debrief are filled only for a resolved hunt.
 * Before resolution the only text taken from the misconception is the authored hints the learner paid for: written to
 * point at the area, never to state the belief.
 */
@Component
class Views {

    private final Misconceptions misconceptions;
    private final Hints hints;
    private final JsonMapper json;

    Views(Misconceptions misconceptions, Hints hints, JsonMapper json) {
        this.misconceptions = misconceptions;
        this.hints = hints;
        this.json = json;
    }

    /** RFC 3339 in UTC to the second, as every date of the contract. */
    static String time(Instant instant) {
        return instant == null ? null : DateTimeFormatter.ISO_INSTANT.format(instant.truncatedTo(ChronoUnit.SECONDS));
    }

    /**
     * The misconception is read for every hunt, to give the authored text of revealed hints and to know whether a hint
     * is left; its own content goes out only once the hunt is resolved.
     */
    Hunt hunt(Hunts.Hunt row) {
        Misconceptions.TopicSummary topic = topics(List.of(row.topicId())).get(row.topicId());
        Misconceptions.Misconception m = misconceptions.find(row.misconceptionId()).orElseThrow();
        List<Hint> revealedHints = hints(row, m);
        Revealed revealed = null;
        Scoring.Score score = null;
        if (row.resolved()) {
            revealed = revealed(m);
            score = json.readValue(row.score(), Scoring.Score.class);
        }
        boolean hintLeft = revealedHints.size() < HuntActions.hintsOffered(row, m);
        return new Hunt(row.id(), topic, row.language(), row.codeSwitching(), row.difficulty(), row.mode(),
                row.classId(), row.status(), new Persona(row.personaName(), row.personaAvatar()), row.turnCount(),
                row.turnLimit(), row.diagnosisAttemptsUsed(), row.diagnosisAttemptLimit(), revealedHints,
                row.hintLimit(), row.hintPenalty(), "TURN".equals(row.pendingJobKind()) ? row.pendingJobId() : null,
                "DIAGNOSIS".equals(row.pendingJobKind()) ? row.pendingJobId() : null,
                allowedActions(row, hintLeft), row.outcome(), score, revealed, time(row.createdAt()),
                time(row.updatedAt()), time(row.lastActivityAt()), row.resolved() ? null : time(row.expiresAt()),
                time(row.resolvedAt()), row.version());
    }

    /**
     * {@code HuntDebrief} of a resolved hunt (BR-09): the misconception, the turns where it showed, the evaluated
     * diagnoses and the score. The caller checks the hunt is resolved.
     */
    Debrief debrief(Hunts.Hunt row, List<Diagnoses.Diagnosis> evaluated, List<UUID> recommendedTopicIds) {
        if (!row.resolved()) {
            throw new IllegalStateException("A debrief exists only after resolution");
        }
        Misconceptions.Misconception m = misconceptions.find(row.misconceptionId()).orElseThrow();
        List<DiagnosisSummary> diagnoses = evaluated.stream()
                .map(d -> new DiagnosisSummary(d.attemptNumber(), d.statement(), d.verdict(), d.feedbackCode()))
                .toList();
        return new Debrief(row.id(), row.outcome(), revealed(m), row.symptomTurns(), row.correctionTurn(), diagnoses,
                json.readValue(row.score(), Scoring.Score.class), recommendedTopicIds);
    }

    /** {@code Hint}: the authored text of each level revealed, in the misconception's language. */
    private List<Hint> hints(Hunts.Hunt row, Misconceptions.Misconception m) {
        Map<Integer, String> texts = new HashMap<>();
        m.hints().forEach(h -> texts.put(h.level(), h.text()));
        return hints.of(row.id()).stream()
                .map(h -> new Hint(h.id(), h.level(), texts.get(h.level()), m.language(), h.pointsCost(),
                        time(h.createdAt())))
                .toList();
    }

    static Hint hint(HuntActions.RevealedHint revealed) {
        Hints.Revealed h = revealed.hint();
        return new Hint(h.id(), h.level(), revealed.text(), revealed.language(), h.pointsCost(), time(h.createdAt()));
    }

    static TurnFlag flag(Flags.Flag flag) {
        return new TurnFlag(flag.id(), flag.turnId(), flag.reason(), time(flag.createdAt()));
    }

    private static Revealed revealed(Misconceptions.Misconception m) {
        return new Revealed(m.id(), m.title(), m.wrongBelief(), m.correctConception(), m.whyTempting(),
                m.conceptTags(), m.language(), new Source(m.sourceKind(), m.courseLabel()));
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
     * Actions allowed now (docs/modules/hunts.md section 3), in the order of the contract's {@code HuntAction}. A
     * pending turn or diagnosis leaves hints and abandonment open; a diagnosis is never offered in CORRECTING.
     */
    static List<String> allowedActions(Hunts.Hunt row, boolean hintLeft) {
        if (row.resolved()) {
            return List.of();
        }
        List<String> actions = new ArrayList<>();
        if (!row.busy()) {
            actions.add("SEND_TURN");
            if ("ACTIVE".equals(row.status())) {
                actions.add("SUBMIT_DIAGNOSIS");
            }
        }
        if (hintLeft) {
            actions.add("REQUEST_HINT");
        }
        actions.add("ABANDON");
        return List.copyOf(actions);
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
            int diagnosisAttemptsUsed, int diagnosisAttemptLimit, List<Hint> hints, int hintLimit, int hintPenalty,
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

    record Hint(UUID id, int level, String text, String language, int pointsCost, String createdAt) {
    }

    record TurnFlag(UUID id, UUID turnId, String reason, String createdAt) {
    }

    record DiagnosisSummary(int attemptNumber, String statement, String verdict, String feedbackCode) {
    }

    /** {@code HuntDebrief}: only for a resolved hunt. */
    record Debrief(UUID huntId, String outcome, Revealed misconception, List<Integer> symptomTurnNumbers,
            Integer correctionTurnNumber, List<DiagnosisSummary> diagnoses, Scoring.Score score,
            List<UUID> recommendedTopicIds) {
    }
}
