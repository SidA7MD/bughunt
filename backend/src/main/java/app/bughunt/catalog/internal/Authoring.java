package app.bughunt.catalog.internal;

import app.bughunt.catalog.MisconceptionDeleted;
import app.bughunt.identity.Administrators;
import app.bughunt.platform.ApiException;
import app.bughunt.platform.ErrorCode;
import app.bughunt.platform.FieldErrorCode;
import app.bughunt.platform.FieldViolation;
import app.bughunt.platform.Ids;
import app.bughunt.realtime.EventType;
import app.bughunt.realtime.Feed;
import app.bughunt.realtime.ResourceType;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Misconception authoring by instructors (docs/modules/misconceptions.md, BR-13): a DRAFT needs only its topic,
 * language, difficulty, title and belief; the rest is checked at submission. Nothing written here reaches a learner
 * before an administrator publishes it, since only PUBLISHED misconceptions are drawn.
 */
@Service
class Authoring {

    private final Drafts drafts;
    private final Administrators administrators;
    private final Feed feed;
    private final ApplicationEventPublisher events;
    private final Ids ids;
    private final JdbcClient jdbc;
    private final TransactionTemplate transactions;
    private final Clock clock;

    Authoring(Drafts drafts, Administrators administrators, Feed feed, ApplicationEventPublisher events, Ids ids,
            JdbcClient jdbc, PlatformTransactionManager transactionManager, Clock clock) {
        this.drafts = drafts;
        this.administrators = administrators;
        this.feed = feed;
        this.events = events;
        this.ids = ids;
        this.jdbc = jdbc;
        this.transactions = new TransactionTemplate(transactionManager);
        this.clock = clock;
    }

    /** createMisconception: the topic must be active ({@code TOPIC_NOT_AVAILABLE}). */
    Drafts.Draft create(UUID authorId, String language, Content content) {
        checkHintLevels(content.hints());
        requireActiveTopic(content.topicId());
        Instant now = clock.instant();
        Drafts.Draft draft = new Drafts.Draft(ids.next(), content.topicId(), language, content.difficulty(),
                content.title(), content.wrongBelief(), content.correctConception(), content.whyTempting(),
                content.symptoms(), content.hints(), content.conceptTags(), "COURSE", content.courseLabel(), "DRAFT",
                null, null, authorId, now, now, null, 1);
        drafts.insert(draft);
        return drafts.find(draft.id(), authorId).orElseThrow();
    }

    /**
     * updateMisconception: ownership, status (DRAFT or REJECTED), version, then the merged content. A REJECTED
     * misconception goes back to DRAFT; its rejection reason stays visible until it is submitted again.
     */
    Drafts.Draft update(UUID authorId, UUID id, int expectedVersion, Function<Drafts.Draft, Content> merge) {
        return transactions.execute(status -> updateLocked(authorId, id, expectedVersion, merge));
    }

    private Drafts.Draft updateLocked(UUID authorId, UUID id, int expectedVersion,
            Function<Drafts.Draft, Content> merge) {
        Drafts.Draft current = drafts.lock(id, authorId).orElseThrow(() -> ApiException.of(ErrorCode.NOT_FOUND));
        if (!current.editable()) {
            throw ApiException.of(ErrorCode.MISCONCEPTION_NOT_EDITABLE);
        }
        if (current.version() != expectedVersion) {
            throw ApiException.of(ErrorCode.VERSION_MISMATCH);
        }
        Content content = merge.apply(current);
        checkHintLevels(content.hints());
        if (!content.topicId().equals(current.topicId())) {
            requireActiveTopic(content.topicId());
        }
        Drafts.Draft changed = new Drafts.Draft(current.id(), content.topicId(), current.language(),
                content.difficulty(), content.title(), content.wrongBelief(), content.correctConception(),
                content.whyTempting(), content.symptoms(), content.hints(), content.conceptTags(),
                current.sourceKind(), content.courseLabel(), "DRAFT", current.rejectionReason(),
                current.reviewComment(), authorId, current.createdAt(), current.updatedAt(), current.publishedAt(),
                current.version());
        drafts.update(changed, clock.instant());
        return drafts.find(id, authorId).orElseThrow();
    }

    /**
     * submitMisconception: a DRAFT only, complete (docs/modules/misconceptions.md section 3), then IN_REVIEW and a
     * signal to the administrators. Runs inside the idempotent transaction.
     */
    Drafts.Draft submit(UUID authorId, UUID id) {
        Drafts.Draft current = drafts.lock(id, authorId).orElseThrow(() -> ApiException.of(ErrorCode.NOT_FOUND));
        if (!"DRAFT".equals(current.status())) {
            throw ApiException.of(ErrorCode.MISCONCEPTION_NOT_EDITABLE);
        }
        List<FieldViolation> missing = new ArrayList<>();
        if (current.correctConception() == null) {
            missing.add(new FieldViolation("correctConception", FieldErrorCode.REQUIRED));
        }
        if (current.whyTempting() == null) {
            missing.add(new FieldViolation("whyTempting", FieldErrorCode.REQUIRED));
        }
        if (current.symptoms().isEmpty()) {
            missing.add(new FieldViolation("symptoms", FieldErrorCode.REQUIRED));
        }
        if (current.hints().isEmpty()) {
            missing.add(new FieldViolation("hints", FieldErrorCode.REQUIRED));
        }
        if (!missing.isEmpty()) {
            throw ApiException.withErrors(ErrorCode.MISCONCEPTION_INCOMPLETE, missing);
        }
        drafts.setStatus(id, "IN_REVIEW", clock.instant());
        for (UUID administrator : administrators.active()) {
            feed.publish(administrator, EventType.ADMIN_REVIEW_SUBMITTED, ResourceType.MISCONCEPTION, id, null, null);
        }
        return drafts.find(id, authorId).orElseThrow();
    }

    /**
     * archiveMisconception: a DRAFT or REJECTED one is deleted with its trial hunts; a PUBLISHED one becomes ARCHIVED
     * and is never drawn again. IN_REVIEW and ARCHIVED: MISCONCEPTION_NOT_EDITABLE.
     */
    void archive(UUID authorId, UUID id) {
        transactions.executeWithoutResult(status -> {
            Drafts.Draft current = drafts.lock(id, authorId).orElseThrow(() -> ApiException.of(ErrorCode.NOT_FOUND));
            if (current.editable()) {
                events.publishEvent(new MisconceptionDeleted(id));
                drafts.delete(id);
            } else if ("PUBLISHED".equals(current.status())) {
                drafts.setStatus(id, "ARCHIVED", clock.instant());
            } else {
                throw ApiException.of(ErrorCode.MISCONCEPTION_NOT_EDITABLE);
            }
        });
    }

    private void requireActiveTopic(UUID topicId) {
        Boolean active = jdbc.sql("""
                        SELECT EXISTS (SELECT 1 FROM catalog.topics t JOIN catalog.subjects s ON s.id = t.subject_id
                                       WHERE t.id = :id AND t.active AND s.active)
                        """)
                .param("id", topicId)
                .query(Boolean.class)
                .single();
        if (!Boolean.TRUE.equals(active)) {
            throw ApiException.of(ErrorCode.TOPIC_NOT_AVAILABLE);
        }
    }

    /** One hint per level: the game reveals them level by level. */
    private static void checkHintLevels(List<Drafts.Hint> hints) {
        Set<Integer> levels = new HashSet<>();
        for (int i = 0; i < hints.size(); i++) {
            if (!levels.add(hints.get(i).level())) {
                throw ApiException.withErrors(ErrorCode.VALIDATION_FAILED,
                        List.of(new FieldViolation("hints[" + i + "].level", FieldErrorCode.NOT_ALLOWED)));
            }
        }
    }

    /** The authored content, whatever the operation that sets it. */
    record Content(UUID topicId, String difficulty, String title, String wrongBelief, String correctConception,
            String whyTempting, List<String> symptoms, List<Drafts.Hint> hints, List<String> conceptTags,
            String courseLabel) {

        Content {
            symptoms = symptoms == null ? List.of() : List.copyOf(symptoms);
            hints = hints == null ? List.of() : List.copyOf(hints);
            conceptTags = conceptTags == null ? List.of() : List.copyOf(conceptTags);
        }
    }
}
