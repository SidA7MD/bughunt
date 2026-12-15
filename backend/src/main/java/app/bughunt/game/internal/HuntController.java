package app.bughunt.game.internal;

import app.bughunt.engine.Engine;
import app.bughunt.identity.Access;
import app.bughunt.identity.Audience;
import app.bughunt.identity.Caller;
import app.bughunt.platform.ApiException;
import app.bughunt.platform.Cursors;
import app.bughunt.platform.ErrorCode;
import app.bughunt.platform.FieldErrorCode;
import app.bughunt.platform.FieldViolation;
import app.bughunt.platform.Idempotency;
import app.bughunt.platform.StoredResponse;
import app.bughunt.reporting.LearnerResults;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.util.List;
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
 * Hunts operations (docs/modules/hunts.md section 1). Another account's hunt answers 404, never 403.
 *
 * <p>Before a hunt action, an expired hunt is resolved in its own transaction (system design section 6.5); then the
 * action runs at most once per {@code Idempotency-Key}. Turns and diagnoses are refused at once with 503 while the AI
 * provider is unavailable, rather than accepted and failed later.
 */
@RestController
class HuntController {

    private static final String PRIVATE = "private, no-cache";
    private static final String NO_STORE = "no-store";
    private static final String TEXT = "^[^\\u0000-\\u0008\\u000B\\u000C\\u000E-\\u001F\\u007F]*$";
    private static final int PROVIDER_RETRY_SECONDS = 30;
    private static final int DEFAULT_LIMIT = 20;
    private static final int MAX_LIMIT = 50;
    /** {@code HuntDebrief.recommendedTopicIds} holds at most 5. */
    private static final int DEBRIEF_TOPICS = 5;

    private final HuntActions actions;
    private final HuntQueries queries;
    private final Expiry expiry;
    private final Views views;
    private final Engine engine;
    private final Idempotency idempotency;
    private final Cursors cursors;
    private final LearnerResults results;
    private final JsonMapper json;

    HuntController(HuntActions actions, HuntQueries queries, Expiry expiry, Views views, Engine engine,
            Idempotency idempotency, Cursors cursors, LearnerResults results, JsonMapper json) {
        this.actions = actions;
        this.queries = queries;
        this.expiry = expiry;
        this.views = views;
        this.engine = engine;
        this.idempotency = idempotency;
        this.cursors = cursors;
        this.results = results;
        this.json = json;
    }

    @PostMapping("/v1/hunts")
    @Access({Audience.LEARNER, Audience.INSTRUCTOR})
    ResponseEntity<String> createHunt(Caller caller, @RequestHeader("Idempotency-Key") UUID key,
            @Valid @RequestBody HuntCreate body) {
        HuntCreate request = new HuntCreate(body.topicId(), body.language(), Boolean.TRUE.equals(body.codeSwitching()),
                body.difficulty(), body.classId());
        StoredResponse response = idempotency.execute(caller.accountId(), key, fingerprint("/v1/hunts", request), () -> {
            Hunts.Hunt hunt = actions.createHunt(caller.accountId(), request.topicId(), request.language(),
                    request.codeSwitching(), request.difficulty(), request.classId());
            return StoredResponse.of(201, "/v1/hunts/" + hunt.id(), json.writeValueAsString(views.hunt(hunt)));
        });
        return response.toResponseEntity();
    }

    /** BR-13: the author plays their misconception as a TRIAL hunt, read afterwards like any hunt. */
    @PostMapping("/v1/instructor/misconceptions/{misconceptionId}/trial-hunts")
    @Access(Audience.INSTRUCTOR)
    ResponseEntity<String> createTrialHunt(Caller caller, @PathVariable UUID misconceptionId,
            @RequestHeader("Idempotency-Key") UUID key, @Valid @RequestBody HuntCreate body) {
        HuntCreate request = new HuntCreate(body.topicId(), body.language(), Boolean.TRUE.equals(body.codeSwitching()),
                body.difficulty(), body.classId());
        String path = "/v1/instructor/misconceptions/" + misconceptionId + "/trial-hunts";
        StoredResponse response = idempotency.execute(caller.accountId(), key, fingerprint(path, request), () -> {
            Hunts.Hunt hunt = actions.createTrialHunt(caller.accountId(), misconceptionId, request.topicId(),
                    request.language(), request.codeSwitching(), request.difficulty(), request.classId());
            return StoredResponse.of(201, "/v1/hunts/" + hunt.id(), json.writeValueAsString(views.hunt(hunt)));
        });
        return response.toResponseEntity();
    }

    @GetMapping("/v1/hunts")
    @Access({Audience.LEARNER, Audience.INSTRUCTOR})
    ResponseEntity<Views.Page<Views.HuntSummary>> listMyHunts(Caller caller,
            @RequestParam(required = false) String scope, @RequestParam(required = false) Integer limit,
            @RequestParam(required = false) String cursor) {
        if (scope != null && !scope.equals("ACTIVE") && !scope.equals("RESOLVED")) {
            throw invalid("scope", FieldErrorCode.PATTERN);
        }
        int size = limit(limit);
        String context = "hunts:" + caller.accountId() + ":" + scope;
        HuntQueries.HuntPosition after = cursor == null ? null
                : HuntQueries.HuntPosition.parse(cursors.decode(context, cursor));
        List<Hunts.Hunt> rows = queries.huntPage(caller.accountId(), scope, after, size + 1);
        String next = null;
        if (rows.size() > size) {
            rows = rows.subList(0, size);
            next = cursors.encode(context, HuntQueries.HuntPosition.of(rows.getLast()).toString());
        }
        return ResponseEntity.ok().header(HttpHeaders.CACHE_CONTROL, NO_STORE)
                .body(new Views.Page<>(views.summaries(rows), next));
    }

    @GetMapping("/v1/hunts/{huntId}")
    @Access({Audience.LEARNER, Audience.INSTRUCTOR})
    ResponseEntity<Views.Hunt> getHunt(Caller caller, @PathVariable UUID huntId,
            @RequestHeader(name = HttpHeaders.IF_NONE_MATCH, required = false) String ifNoneMatch) {
        expiry.resolveIfExpired(huntId);
        Hunts.Hunt hunt = queries.hunt(caller.accountId(), huntId);
        String etag = "\"" + hunt.version() + "\"";
        if (etag.equals(ifNoneMatch)) {
            return ResponseEntity.status(HttpStatus.NOT_MODIFIED).eTag(etag).build();
        }
        return ResponseEntity.ok().eTag(etag).header(HttpHeaders.CACHE_CONTROL, PRIVATE).body(views.hunt(hunt));
    }

    @GetMapping("/v1/hunts/{huntId}/turns")
    @Access({Audience.LEARNER, Audience.INSTRUCTOR})
    ResponseEntity<Views.Page<Views.Turn>> listTurns(Caller caller, @PathVariable UUID huntId,
            @RequestParam(required = false) Integer limit, @RequestParam(required = false) String cursor) {
        int size = limit(limit);
        queries.hunt(caller.accountId(), huntId);
        String context = "turns:" + caller.accountId() + ":" + huntId;
        int after = cursor == null ? 0 : parseNumber(cursors.decode(context, cursor));
        List<Turns.Turn> rows = queries.turnPage(huntId, after, size + 1);
        String next = null;
        if (rows.size() > size) {
            rows = rows.subList(0, size);
            next = cursors.encode(context, Integer.toString(rows.getLast().number()));
        }
        return ResponseEntity.ok().header(HttpHeaders.CACHE_CONTROL, NO_STORE)
                .body(new Views.Page<>(rows.stream().map(Views::turn).toList(), next));
    }

    @PostMapping("/v1/hunts/{huntId}/turns")
    @Access({Audience.LEARNER, Audience.INSTRUCTOR})
    ResponseEntity<String> createTurn(Caller caller, @PathVariable UUID huntId,
            @RequestHeader("Idempotency-Key") UUID key, @Valid @RequestBody TurnCreate body) {
        requireEngine();
        expiry.resolveIfExpired(huntId);
        String path = "/v1/hunts/" + huntId + "/turns";
        StoredResponse response = idempotency.execute(caller.accountId(), key, fingerprint(path, body), () -> {
            Turns.Turn turn = actions.createTurn(caller.accountId(), huntId, body.huntVersion(), body.message());
            return StoredResponse.of(202, path + "/" + turn.id(), json.writeValueAsString(Views.turn(turn)));
        });
        return response.toResponseEntity();
    }

    @GetMapping("/v1/hunts/{huntId}/turns/{turnId}")
    @Access({Audience.LEARNER, Audience.INSTRUCTOR})
    ResponseEntity<Views.Turn> getTurn(Caller caller, @PathVariable UUID huntId, @PathVariable UUID turnId) {
        queries.hunt(caller.accountId(), huntId);
        return ResponseEntity.ok().header(HttpHeaders.CACHE_CONTROL, NO_STORE)
                .body(Views.turn(queries.turn(huntId, turnId)));
    }

    @PostMapping("/v1/hunts/{huntId}/diagnoses")
    @Access({Audience.LEARNER, Audience.INSTRUCTOR})
    ResponseEntity<String> createDiagnosis(Caller caller, @PathVariable UUID huntId,
            @RequestHeader("Idempotency-Key") UUID key, @Valid @RequestBody DiagnosisCreate body) {
        requireEngine();
        expiry.resolveIfExpired(huntId);
        String path = "/v1/hunts/" + huntId + "/diagnoses";
        StoredResponse response = idempotency.execute(caller.accountId(), key, fingerprint(path, body), () -> {
            Diagnoses.Diagnosis diagnosis = actions.createDiagnosis(caller.accountId(), huntId, body.huntVersion(),
                    body.statement());
            return StoredResponse.of(202, path + "/" + diagnosis.id(),
                    json.writeValueAsString(Views.diagnosis(diagnosis)));
        });
        return response.toResponseEntity();
    }

    @GetMapping("/v1/hunts/{huntId}/diagnoses/{diagnosisId}")
    @Access({Audience.LEARNER, Audience.INSTRUCTOR})
    ResponseEntity<Views.Diagnosis> getDiagnosis(Caller caller, @PathVariable UUID huntId,
            @PathVariable UUID diagnosisId) {
        queries.hunt(caller.accountId(), huntId);
        return ResponseEntity.ok().header(HttpHeaders.CACHE_CONTROL, NO_STORE)
                .body(Views.diagnosis(queries.diagnosis(huntId, diagnosisId)));
    }

    @PostMapping("/v1/hunts/{huntId}/abandonment")
    @Access({Audience.LEARNER, Audience.INSTRUCTOR})
    ResponseEntity<String> abandonHunt(Caller caller, @PathVariable UUID huntId,
            @RequestHeader("Idempotency-Key") UUID key, @Valid @RequestBody HuntActionRequest body) {
        expiry.resolveIfExpired(huntId);
        String path = "/v1/hunts/" + huntId + "/abandonment";
        StoredResponse response = idempotency.execute(caller.accountId(), key, fingerprint(path, body), () -> {
            Hunts.Hunt hunt = actions.abandon(caller.accountId(), huntId, body.huntVersion());
            return StoredResponse.of(200, null, json.writeValueAsString(views.hunt(hunt)));
        });
        return response.toResponseEntity();
    }

    /** No AI call: served while the provider is down. The hint has no address of its own (read in getHunt). */
    @PostMapping("/v1/hunts/{huntId}/hints")
    @Access({Audience.LEARNER, Audience.INSTRUCTOR})
    ResponseEntity<String> createHint(Caller caller, @PathVariable UUID huntId,
            @RequestHeader("Idempotency-Key") UUID key, @Valid @RequestBody HuntActionRequest body) {
        expiry.resolveIfExpired(huntId);
        String path = "/v1/hunts/" + huntId + "/hints";
        StoredResponse response = idempotency.execute(caller.accountId(), key, fingerprint(path, body), () -> {
            HuntActions.RevealedHint hint = actions.createHint(caller.accountId(), huntId, body.huntVersion());
            return StoredResponse.of(201, null, json.writeValueAsString(Views.hint(hint)));
        });
        return response.toResponseEntity();
    }

    /** BR-09: only after resolution; an expired hunt is resolved first, so its debrief is ready. */
    @GetMapping("/v1/hunts/{huntId}/debrief")
    @Access({Audience.LEARNER, Audience.INSTRUCTOR})
    ResponseEntity<Views.Debrief> getHuntDebrief(Caller caller, @PathVariable UUID huntId) {
        expiry.resolveIfExpired(huntId);
        Hunts.Hunt hunt = queries.hunt(caller.accountId(), huntId);
        if (!hunt.resolved()) {
            throw ApiException.of(ErrorCode.HUNT_NOT_RESOLVED);
        }
        Views.Debrief debrief = views.debrief(hunt, queries.evaluatedDiagnoses(huntId),
                results.recommendedTopics(caller.accountId(), DEBRIEF_TOPICS));
        return ResponseEntity.ok().header(HttpHeaders.CACHE_CONTROL, NO_STORE).body(debrief);
    }

    /** BR-04 quality loop: the report goes to the administrators' review. Never read back by the learner. */
    @PostMapping("/v1/hunts/{huntId}/turns/{turnId}/flags")
    @Access({Audience.LEARNER, Audience.INSTRUCTOR})
    ResponseEntity<String> flagTurn(Caller caller, @PathVariable UUID huntId, @PathVariable UUID turnId,
            @RequestHeader("Idempotency-Key") UUID key, @Valid @RequestBody TurnFlagCreate body) {
        String path = "/v1/hunts/" + huntId + "/turns/" + turnId + "/flags";
        StoredResponse response = idempotency.execute(caller.accountId(), key, fingerprint(path, body), () -> {
            Flags.Flag flag = actions.flagTurn(caller.accountId(), huntId, turnId, body.reason(), body.comment());
            return StoredResponse.of(201, null, json.writeValueAsString(Views.flag(flag)));
        });
        return response.toResponseEntity();
    }

    private void requireEngine() {
        if (!engine.available()) {
            throw ApiException.withRetryAfter(ErrorCode.SERVICE_UNAVAILABLE, PROVIDER_RETRY_SECONDS);
        }
    }

    /** The body as parsed and completed with its defaults: two requests with the same meaning match. */
    private byte[] fingerprint(String path, Object body) {
        return Idempotency.fingerprint("POST", path, json.writeValueAsBytes(body));
    }

    private static int limit(Integer limit) {
        if (limit == null) {
            return DEFAULT_LIMIT;
        }
        if (limit < 1 || limit > MAX_LIMIT) {
            throw invalid("limit", FieldErrorCode.OUT_OF_RANGE);
        }
        return limit;
    }

    private static int parseNumber(String position) {
        try {
            return Integer.parseInt(position);
        } catch (NumberFormatException e) {
            throw invalid("cursor", FieldErrorCode.INVALID_FORMAT);
        }
    }

    private static ApiException invalid(String field, FieldErrorCode code) {
        return ApiException.withErrors(ErrorCode.VALIDATION_FAILED, List.of(new FieldViolation(field, code)));
    }

    /** {@code HuntCreate}. */
    record HuntCreate(
            @NotNull UUID topicId,
            @NotNull @Pattern(regexp = "^(ar|fr|en)$") String language,
            Boolean codeSwitching,
            @NotNull @Pattern(regexp = "^(EASY|MEDIUM|HARD)$") String difficulty,
            UUID classId) {
    }

    /** {@code TurnCreate}. */
    record TurnCreate(
            @NotNull @Min(1) @Max(Integer.MAX_VALUE) Long huntVersion,
            @NotNull @Size(min = 1, max = 2000) @Pattern(regexp = TEXT) String message) {
    }

    /** {@code DiagnosisCreate}. */
    record DiagnosisCreate(
            @NotNull @Min(1) @Max(Integer.MAX_VALUE) Long huntVersion,
            @NotNull @Size(min = 10, max = 500) @Pattern(regexp = TEXT) String statement) {
    }

    /** {@code TurnFlagCreate}. */
    record TurnFlagCreate(
            @NotNull @Pattern(regexp = "^(BROKE_CHARACTER|REVEALED_MISCONCEPTION|INCONSISTENT_BELIEF|WRONG_LANGUAGE"
                    + "|INAPPROPRIATE|OTHER)$") String reason,
            @Size(min = 1, max = 500) @Pattern(regexp = TEXT) String comment) {
    }

    /** {@code HuntActionRequest}. */
    record HuntActionRequest(@NotNull @Min(1) @Max(Integer.MAX_VALUE) Long huntVersion) {
    }
}
