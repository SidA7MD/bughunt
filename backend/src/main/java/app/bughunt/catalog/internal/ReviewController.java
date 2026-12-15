package app.bughunt.catalog.internal;

import app.bughunt.catalog.Misconceptions;
import app.bughunt.identity.Access;
import app.bughunt.identity.AccessIdentity;
import app.bughunt.identity.Audience;
import app.bughunt.identity.Caller;
import app.bughunt.platform.ApiException;
import app.bughunt.platform.Cursors;
import app.bughunt.platform.ETags;
import app.bughunt.platform.ErrorCode;
import app.bughunt.platform.FieldErrorCode;
import app.bughunt.platform.FieldViolation;
import app.bughunt.platform.Idempotency;
import app.bughunt.platform.StoredResponse;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.databind.json.JsonMapper;

/**
 * The review queue and its decisions (docs/modules/misconceptions.md section 1), on the administration host. The
 * content stays in the Catalog module; the decision is audited through the Admin module's audit log.
 */
@RestController
class ReviewController {

    private static final String QUEUE = "/v1/admin/misconception-reviews";
    private static final String MISCONCEPTION = "/v1/admin/misconceptions/{misconceptionId}";
    private static final String DECISIONS = "/v1/admin/misconceptions/{misconceptionId}/review-decisions";
    private static final String TEXT = "^[^\\u0000-\\u0008\\u000B\\u000C\\u000E-\\u001F\\u007F]*$";
    private static final String CURSOR_CONTEXT = "review-queue";

    private final Drafts drafts;
    private final Reviews reviews;
    private final Misconceptions misconceptions;
    private final Idempotency idempotency;
    private final Cursors cursors;
    private final JsonMapper json;

    ReviewController(Drafts drafts, Reviews reviews, Misconceptions misconceptions, Idempotency idempotency,
            Cursors cursors, JsonMapper json) {
        this.drafts = drafts;
        this.reviews = reviews;
        this.misconceptions = misconceptions;
        this.idempotency = idempotency;
        this.cursors = cursors;
        this.json = json;
    }

    @GetMapping(QUEUE)
    @Access(Audience.ADMIN)
    ResponseEntity<AuthoringController.Page<AuthoringController.Summary>> listReviewQueue(
            @RequestParam(required = false) Integer limit, @RequestParam(required = false) String cursor) {
        int size = AuthoringController.limit(limit);
        Drafts.Position after = cursor == null ? null
                : AuthoringController.position(cursors.decode(CURSOR_CONTEXT, cursor));
        List<Drafts.Draft> rows = drafts.reviewQueue(after, size + 1);
        String next = null;
        if (rows.size() > size) {
            rows = rows.subList(0, size);
            Drafts.Draft last = rows.getLast();
            next = cursors.encode(CURSOR_CONTEXT,
                    ChronoUnit.MICROS.between(Instant.EPOCH, last.updatedAt()) + "|" + last.id());
        }
        Map<UUID, Misconceptions.TopicSummary> topics =
                misconceptions.topics(rows.stream().map(Drafts.Draft::topicId).toList());
        return ResponseEntity.ok().header(HttpHeaders.CACHE_CONTROL, "no-store")
                .body(new AuthoringController.Page<>(AuthoringController.summaries(rows, topics), next));
    }

    /** getReviewMisconception: any author's misconception, any status, with everything the review checks. */
    @GetMapping(MISCONCEPTION)
    @Access(Audience.ADMIN)
    ResponseEntity<AuthoringController.Misconception> getReviewMisconception(@PathVariable UUID misconceptionId,
            @RequestHeader(name = HttpHeaders.IF_NONE_MATCH, required = false) String ifNoneMatch) {
        Drafts.Draft draft = drafts.findForReview(misconceptionId)
                .orElseThrow(() -> ApiException.of(ErrorCode.NOT_FOUND));
        String etag = "\"" + draft.version() + "\"";
        if (ETags.matches(ifNoneMatch, etag)) {
            return ResponseEntity.status(HttpStatus.NOT_MODIFIED).eTag(etag).build();
        }
        Misconceptions.TopicSummary topic = misconceptions.topics(List.of(draft.topicId())).get(draft.topicId());
        return ResponseEntity.ok().eTag(etag).header(HttpHeaders.CACHE_CONTROL, "private, no-cache")
                .body(AuthoringController.view(draft, topic));
    }

    @PostMapping(DECISIONS)
    @Access(Audience.ADMIN)
    ResponseEntity<String> decideMisconceptionReview(Caller caller, AccessIdentity identity,
            @PathVariable UUID misconceptionId, @RequestHeader("Idempotency-Key") UUID key,
            @Valid @RequestBody ReviewDecision body) {
        boolean approved = "APPROVE".equals(body.decision());
        if (approved && body.rejectionReason() != null) {
            throw invalid("rejectionReason", FieldErrorCode.NOT_ALLOWED);
        }
        if (!approved && body.rejectionReason() == null) {
            throw invalid("rejectionReason", FieldErrorCode.REQUIRED);
        }
        String path = "/v1/admin/misconceptions/" + misconceptionId + "/review-decisions";
        byte[] fingerprint = Idempotency.fingerprint("POST", path, json.writeValueAsBytes(body));
        StoredResponse response = idempotency.execute(caller.accountId(), key, fingerprint, () -> {
            Drafts.Draft decided = reviews.decide(caller.accountId(), identity, misconceptionId, approved,
                    body.rejectionReason(), body.comment());
            Misconceptions.TopicSummary topic =
                    misconceptions.topics(List.of(decided.topicId())).get(decided.topicId());
            return StoredResponse.of(200, null, json.writeValueAsString(AuthoringController.view(decided, topic)));
        });
        return response.toResponseEntity();
    }

    private static ApiException invalid(String field, FieldErrorCode code) {
        return ApiException.withErrors(ErrorCode.VALIDATION_FAILED, List.of(new FieldViolation(field, code)));
    }

    /** {@code ReviewDecision}. */
    record ReviewDecision(
            @NotNull @Pattern(regexp = "^(APPROVE|REJECT)$") String decision,
            @Pattern(regexp = "^(INACCURATE|TOO_OBVIOUS|DUPLICATE|UNSAFE_CONTENT|INCOMPLETE|OTHER)$")
            String rejectionReason,
            @Size(min = 1, max = 500) @Pattern(regexp = TEXT) String comment) {
    }
}
