package app.bughunt.catalog.internal;

import app.bughunt.catalog.Misconceptions;
import app.bughunt.identity.Access;
import app.bughunt.identity.Audience;
import app.bughunt.identity.Caller;
import app.bughunt.platform.ApiException;
import app.bughunt.platform.BodyValidation;
import app.bughunt.platform.Cursors;
import app.bughunt.platform.ErrorCode;
import app.bughunt.platform.FieldErrorCode;
import app.bughunt.platform.FieldViolation;
import app.bughunt.platform.Idempotency;
import app.bughunt.platform.StoredResponse;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.time.Instant;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * Misconception authoring (docs/modules/misconceptions.md section 1), for the author only: another instructor's
 * misconception answers 404. {@code createTrialHunt} lives with the hunts, in the Game module.
 */
@RestController
class AuthoringController {

    private static final String BASE = "/v1/instructor/misconceptions";
    private static final String NO_STORE = "no-store";
    private static final String PRIVATE = "private, no-cache";
    private static final String LINE = "^[^\\u0000-\\u001F\\u007F]*$";
    private static final String TEXT = "^[^\\u0000-\\u0008\\u000B\\u000C\\u000E-\\u001F\\u007F]*$";
    private static final java.util.regex.Pattern ETAG = java.util.regex.Pattern.compile("^\"([0-9]{1,9})\"$");
    private static final Set<String> STATUSES = Set.of("DRAFT", "IN_REVIEW", "PUBLISHED", "REJECTED", "ARCHIVED");
    /** {@code MisconceptionUpdate}: what a patch may set, and which of these may be set to null. */
    private static final Set<String> PATCHABLE = Set.of("topicId", "difficulty", "title", "wrongBelief",
            "correctConception", "whyTempting", "symptoms", "hints", "conceptTags", "courseLabel");
    private static final Set<String> NULLABLE = Set.of("correctConception", "whyTempting", "courseLabel");
    private static final int DEFAULT_LIMIT = 20;
    private static final int MAX_LIMIT = 50;

    private final Authoring authoring;
    private final Drafts drafts;
    private final Misconceptions misconceptions;
    private final Idempotency idempotency;
    private final BodyValidation validation;
    private final Cursors cursors;
    private final JsonMapper json;

    AuthoringController(Authoring authoring, Drafts drafts, Misconceptions misconceptions, Idempotency idempotency,
            BodyValidation validation, Cursors cursors, JsonMapper json) {
        this.authoring = authoring;
        this.drafts = drafts;
        this.misconceptions = misconceptions;
        this.idempotency = idempotency;
        this.validation = validation;
        this.cursors = cursors;
        this.json = json;
    }

    @PostMapping(BASE)
    @Access(Audience.INSTRUCTOR)
    ResponseEntity<String> createMisconception(Caller caller, @RequestHeader("Idempotency-Key") UUID key,
            @Valid @RequestBody MisconceptionCreate body) {
        byte[] fingerprint = Idempotency.fingerprint("POST", BASE, json.writeValueAsBytes(body));
        StoredResponse response = idempotency.execute(caller.accountId(), key, fingerprint, () -> {
            Drafts.Draft draft = authoring.create(caller.accountId(), body.language(), body.content());
            return StoredResponse.of(201, BASE + "/" + draft.id(), json.writeValueAsString(view(draft)));
        });
        return response.toResponseEntity();
    }

    @GetMapping(BASE)
    @Access(Audience.INSTRUCTOR)
    ResponseEntity<Page<Summary>> listMyMisconceptions(Caller caller,
            @RequestParam(required = false) String status, @RequestParam(required = false) Integer limit,
            @RequestParam(required = false) String cursor) {
        if (status != null && !STATUSES.contains(status)) {
            throw invalid("status", FieldErrorCode.PATTERN);
        }
        int size = limit(limit);
        String context = "misconceptions:" + caller.accountId() + ":" + status;
        Drafts.Position after = cursor == null ? null : position(cursors.decode(context, cursor));
        List<Drafts.Draft> rows = drafts.page(caller.accountId(), status, after, size + 1);
        String next = null;
        if (rows.size() > size) {
            rows = rows.subList(0, size);
            Drafts.Draft last = rows.getLast();
            next = cursors.encode(context, ChronoUnit.MICROS.between(Instant.EPOCH, last.updatedAt()) + "|" + last.id());
        }
        Map<UUID, Misconceptions.TopicSummary> topics =
                misconceptions.topics(rows.stream().map(Drafts.Draft::topicId).toList());
        return ResponseEntity.ok().header(HttpHeaders.CACHE_CONTROL, NO_STORE)
                .body(new Page<>(summaries(rows, topics), next));
    }

    @GetMapping(BASE + "/{misconceptionId}")
    @Access(Audience.INSTRUCTOR)
    ResponseEntity<Misconception> getMisconception(Caller caller, @PathVariable UUID misconceptionId,
            @RequestHeader(name = HttpHeaders.IF_NONE_MATCH, required = false) String ifNoneMatch) {
        Drafts.Draft draft = drafts.find(misconceptionId, caller.accountId())
                .orElseThrow(() -> ApiException.of(ErrorCode.NOT_FOUND));
        String etag = "\"" + draft.version() + "\"";
        if (etag.equals(ifNoneMatch)) {
            return ResponseEntity.status(HttpStatus.NOT_MODIFIED).eTag(etag).header(HttpHeaders.CACHE_CONTROL, PRIVATE)
                    .build();
        }
        return ResponseEntity.ok().eTag(etag).header(HttpHeaders.CACHE_CONTROL, PRIVATE).body(view(draft));
    }

    /** JSON Merge Patch (RFC 7396) on the stored content; the merged result is checked as a whole. */
    @PatchMapping(path = BASE + "/{misconceptionId}", consumes = "application/merge-patch+json")
    @Access(Audience.INSTRUCTOR)
    ResponseEntity<Misconception> updateMisconception(Caller caller, @PathVariable UUID misconceptionId,
            @RequestHeader(HttpHeaders.IF_MATCH) String ifMatch, @RequestBody JsonNode patch) {
        java.util.regex.Matcher version = ETAG.matcher(ifMatch);
        if (!version.matches()) {
            throw ApiException.of(ErrorCode.MALFORMED_REQUEST);
        }
        checkPatchShape(patch);
        Drafts.Draft updated = authoring.update(caller.accountId(), misconceptionId,
                Integer.parseInt(version.group(1)), current -> merge(current, (ObjectNode) patch));
        return ResponseEntity.ok().eTag("\"" + updated.version() + "\"").header(HttpHeaders.CACHE_CONTROL, PRIVATE)
                .body(view(updated));
    }

    @DeleteMapping(BASE + "/{misconceptionId}")
    @Access(Audience.INSTRUCTOR)
    ResponseEntity<Void> archiveMisconception(Caller caller, @PathVariable UUID misconceptionId) {
        authoring.archive(caller.accountId(), misconceptionId);
        return ResponseEntity.noContent().header(HttpHeaders.CACHE_CONTROL, NO_STORE).build();
    }

    @PostMapping(BASE + "/{misconceptionId}/review-submissions")
    @Access(Audience.INSTRUCTOR)
    ResponseEntity<String> submitMisconception(Caller caller, @PathVariable UUID misconceptionId,
            @RequestHeader("Idempotency-Key") UUID key) {
        String path = BASE + "/" + misconceptionId + "/review-submissions";
        StoredResponse response = idempotency.execute(caller.accountId(), key,
                Idempotency.fingerprint("POST", path, new byte[0]), () -> {
                    Drafts.Draft submitted = authoring.submit(caller.accountId(), misconceptionId);
                    return StoredResponse.of(200, null, json.writeValueAsString(view(submitted)));
                });
        return response.toResponseEntity();
    }

    /** A patch is a non-empty object naming only {@code MisconceptionUpdate} fields; null only where allowed. */
    private static void checkPatchShape(JsonNode patch) {
        if (!patch.isObject()) {
            throw ApiException.of(ErrorCode.MALFORMED_REQUEST);
        }
        if (patch.isEmpty()) {
            throw invalid("body", FieldErrorCode.REQUIRED);
        }
        List<FieldViolation> errors = new ArrayList<>();
        for (String name : patch.propertyNames()) {
            if (!PATCHABLE.contains(name)) {
                errors.add(new FieldViolation(name, FieldErrorCode.NOT_ALLOWED));
            } else if (patch.get(name).isNull() && !NULLABLE.contains(name)) {
                errors.add(new FieldViolation(name, FieldErrorCode.REQUIRED));
            }
        }
        if (!errors.isEmpty()) {
            throw ApiException.withErrors(ErrorCode.VALIDATION_FAILED, errors);
        }
    }

    private Authoring.Content merge(Drafts.Draft current, ObjectNode patch) {
        ObjectNode merged = (ObjectNode) json.valueToTree(ContentBody.of(current));
        for (String name : patch.propertyNames()) {
            merged.set(name, patch.get(name));
        }
        ContentBody body;
        try {
            body = json.treeToValue(merged, ContentBody.class);
        } catch (JacksonException e) {
            String field = e.getPath().isEmpty() || e.getPath().getFirst().getPropertyName() == null ? "body"
                    : e.getPath().getFirst().getPropertyName();
            throw invalid(field, FieldErrorCode.INVALID_FORMAT);
        }
        validation.check(body);
        return body.content();
    }

    private Misconception view(Drafts.Draft d) {
        return view(d, misconceptions.topics(List.of(d.topicId())).get(d.topicId()));
    }

    /** {@code Misconception}: the full content, for its author or a reviewer. */
    static Misconception view(Drafts.Draft d, Misconceptions.TopicSummary topic) {
        return new Misconception(d.id(), topic, d.language(), d.difficulty(), d.title(), d.wrongBelief(),
                d.correctConception(), d.whyTempting(), d.symptoms(),
                d.hints().stream().map(h -> new HintDraft(h.level(), h.text())).toList(), d.conceptTags(),
                new Source(d.sourceKind(), d.courseLabel()), d.status(), d.rejectionReason(), d.reviewComment(),
                d.authorId(), time(d.createdAt()), time(d.updatedAt()), time(d.publishedAt()), d.version());
    }

    /** {@code MisconceptionSummary} items, in the order of the rows. */
    static List<Summary> summaries(List<Drafts.Draft> rows, Map<UUID, Misconceptions.TopicSummary> topics) {
        return rows.stream()
                .map(d -> new Summary(d.id(), topics.get(d.topicId()), d.language(), d.difficulty(), d.title(),
                        d.status(), d.authorId(), time(d.updatedAt())))
                .toList();
    }

    static Drafts.Position position(String text) {
        int separator = text.indexOf('|');
        try {
            return new Drafts.Position(Instant.EPOCH.plus(Long.parseLong(text.substring(0, separator)),
                    ChronoUnit.MICROS), UUID.fromString(text.substring(separator + 1)));
        } catch (RuntimeException e) {
            throw invalid("cursor", FieldErrorCode.INVALID_FORMAT);
        }
    }

    static int limit(Integer limit) {
        if (limit == null) {
            return DEFAULT_LIMIT;
        }
        if (limit < 1 || limit > MAX_LIMIT) {
            throw invalid("limit", FieldErrorCode.OUT_OF_RANGE);
        }
        return limit;
    }

    static ApiException invalid(String field, FieldErrorCode code) {
        return ApiException.withErrors(ErrorCode.VALIDATION_FAILED, List.of(new FieldViolation(field, code)));
    }

    private static String time(Instant instant) {
        return instant == null ? null : DateTimeFormatter.ISO_INSTANT.format(instant.truncatedTo(ChronoUnit.SECONDS));
    }

    /** {@code HintDraft}. */
    record HintDraft(
            @NotNull @Min(1) @Max(3) Integer level,
            @NotNull @Size(min = 1, max = 300) @Pattern(regexp = TEXT) String text) {
    }

    /** {@code MisconceptionCreate}. */
    record MisconceptionCreate(
            @NotNull UUID topicId,
            @NotNull @Pattern(regexp = "^(ar|fr|en)$") String language,
            @NotNull @Pattern(regexp = "^(EASY|MEDIUM|HARD)$") String difficulty,
            @NotNull @Size(min = 1, max = 120) @Pattern(regexp = LINE) String title,
            @NotNull @Size(min = 1, max = 500) @Pattern(regexp = TEXT) String wrongBelief,
            @Size(min = 1, max = 1000) @Pattern(regexp = TEXT) String correctConception,
            @Size(min = 1, max = 1000) @Pattern(regexp = TEXT) String whyTempting,
            @Size(max = 5) List<@NotNull @Size(min = 1, max = 300) @Pattern(regexp = TEXT) String> symptoms,
            @Size(max = 3) List<@NotNull @Valid HintDraft> hints,
            @Size(max = 10) List<@NotNull @Pattern(regexp = "^[a-z0-9-]{1,40}$") String> conceptTags,
            @Size(min = 1, max = 120) @Pattern(regexp = LINE) String courseLabel) {

        Authoring.Content content() {
            return new ContentBody(topicId, difficulty, title, wrongBelief, correctConception, whyTempting, symptoms,
                    hints, conceptTags, courseLabel).content();
        }
    }

    /** The content once a patch is merged onto it: {@code MisconceptionUpdate} rules on the whole. */
    record ContentBody(
            @NotNull UUID topicId,
            @NotNull @Pattern(regexp = "^(EASY|MEDIUM|HARD)$") String difficulty,
            @NotNull @Size(min = 1, max = 120) @Pattern(regexp = LINE) String title,
            @NotNull @Size(min = 1, max = 500) @Pattern(regexp = TEXT) String wrongBelief,
            @Size(min = 1, max = 1000) @Pattern(regexp = TEXT) String correctConception,
            @Size(min = 1, max = 1000) @Pattern(regexp = TEXT) String whyTempting,
            @NotNull @Size(max = 5) List<@NotNull @Size(min = 1, max = 300) @Pattern(regexp = TEXT) String> symptoms,
            @NotNull @Size(max = 3) List<@NotNull @Valid HintDraft> hints,
            @NotNull @Size(max = 10) List<@NotNull @Pattern(regexp = "^[a-z0-9-]{1,40}$") String> conceptTags,
            @Size(min = 1, max = 120) @Pattern(regexp = LINE) String courseLabel) {

        static ContentBody of(Drafts.Draft d) {
            return new ContentBody(d.topicId(), d.difficulty(), d.title(), d.wrongBelief(), d.correctConception(),
                    d.whyTempting(), d.symptoms(),
                    d.hints().stream().map(h -> new HintDraft(h.level(), h.text())).toList(), d.conceptTags(),
                    d.courseLabel());
        }

        Authoring.Content content() {
            List<Drafts.Hint> drafted = hints == null ? List.of()
                    : hints.stream().map(h -> new Drafts.Hint(h.level(), h.text())).toList();
            return new Authoring.Content(topicId, difficulty, title, wrongBelief, correctConception, whyTempting,
                    symptoms, drafted, conceptTags, courseLabel);
        }
    }

    record Source(String kind, String courseLabel) {
    }

    /** {@code Misconception}, as its author sees it. */
    record Misconception(UUID id, Misconceptions.TopicSummary topic, String language, String difficulty, String title,
            String wrongBelief, String correctConception, String whyTempting, List<String> symptoms,
            List<HintDraft> hints, List<String> conceptTags, Source source, String status, String rejectionReason,
            String reviewComment, UUID authorId, String createdAt, String updatedAt, String publishedAt,
            int version) {
    }

    /** {@code MisconceptionSummary}. */
    record Summary(UUID id, Misconceptions.TopicSummary topic, String language, String difficulty, String title,
            String status, UUID authorId, String updatedAt) {
    }

    record Page<T>(List<T> items, String nextCursor) {
    }
}
