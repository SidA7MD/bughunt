package app.bughunt.identity.internal;

import app.bughunt.identity.Access;
import app.bughunt.identity.Audience;
import app.bughunt.identity.Caller;
import app.bughunt.identity.LearnerStats;
import app.bughunt.platform.ApiException;
import app.bughunt.platform.ErrorCode;
import app.bughunt.platform.FieldErrorCode;
import app.bughunt.platform.FieldViolation;
import app.bughunt.platform.Idempotency;
import app.bughunt.platform.StoredResponse;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.text.Normalizer;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.databind.JsonNode;

/** getMe, updateMe (JSON Merge Patch with If-Match), deleteMyAccount (BR-16, keyed, no code since ADR 0013). */
@RestController
class MeController {

    /** Personal resource read often: local cache allowed, revalidated with ETag (docs/01-conventions.md section 9). */
    private static final String PRIVATE = "private, no-cache";
    private static final java.util.regex.Pattern ETAG = java.util.regex.Pattern.compile("^\"([0-9]{1,9})\"$");
    private static final java.util.regex.Pattern CONTROL = java.util.regex.Pattern.compile("[\\u0000-\\u001F\\u007F]");
    private static final Set<String> LANGUAGES = Set.of("ar", "fr", "en");

    private final Accounts accounts;
    private final Sessions sessions;
    private final LearnerStats stats;
    private final Idempotency idempotency;

    MeController(Accounts accounts, Sessions sessions, LearnerStats stats, Idempotency idempotency) {
        this.accounts = accounts;
        this.sessions = sessions;
        this.stats = stats;
        this.idempotency = idempotency;
    }

    @GetMapping("/v1/me")
    @Access(Audience.ANY)
    ResponseEntity<Views.Me> getMe(Caller caller,
            @RequestHeader(name = HttpHeaders.IF_NONE_MATCH, required = false) String ifNoneMatch) {
        Accounts.Account account = accounts.find(caller.accountId()).orElseThrow(() -> ApiException.of(ErrorCode.NOT_FOUND));
        String etag = "\"" + account.version() + "\"";
        if (etag.equals(ifNoneMatch)) {
            return ResponseEntity.status(HttpStatus.NOT_MODIFIED).eTag(etag).header(HttpHeaders.CACHE_CONTROL, PRIVATE)
                    .build();
        }
        return ResponseEntity.ok().eTag(etag).header(HttpHeaders.CACHE_CONTROL, PRIVATE)
                .body(Views.me(account, stats.of(account.id())));
    }

    @PatchMapping(path = "/v1/me", consumes = "application/merge-patch+json")
    @Access(Audience.ANY)
    ResponseEntity<Views.Me> updateMe(Caller caller, @RequestHeader(HttpHeaders.IF_MATCH) String ifMatch,
            @RequestBody JsonNode patch) {
        java.util.regex.Matcher version = ETAG.matcher(ifMatch);
        if (!version.matches()) {
            throw ApiException.of(ErrorCode.MALFORMED_REQUEST);
        }
        Change change = change(patch);
        Accounts.Account updated = accounts.update(caller.accountId(), Integer.parseInt(version.group(1)),
                        change.displayName(), change.language())
                .orElseThrow(() -> ApiException.of(ErrorCode.VERSION_MISMATCH));
        return ResponseEntity.ok().eTag("\"" + updated.version() + "\"").header(HttpHeaders.CACHE_CONTROL, PRIVATE)
                .body(Views.me(updated, stats.of(updated.id())));
    }

    /** The body is optional and its deprecated code fields are ignored: the key alone identifies the intention. */
    @PostMapping("/v1/me/account-deletion")
    @Access(Audience.ANY)
    ResponseEntity<String> deleteMyAccount(Caller caller, @RequestHeader("Idempotency-Key") UUID key,
            @Valid @RequestBody(required = false) AccountDeletionRequest ignored) {
        byte[] request = Idempotency.fingerprint("POST", "/v1/me/account-deletion", new byte[0]);
        StoredResponse response = idempotency.execute(caller.accountId(), key, request, () -> {
            sessions.deleteAccount(caller.accountId());
            return StoredResponse.of(204, null, null);
        });
        return response.toResponseEntity();
    }

    /** {@code MeUpdate}: at least one property; displayName 1 to 40 characters without control characters. */
    private static Change change(JsonNode patch) {
        if (!patch.isObject() || patch.isEmpty()) {
            throw ApiException.withErrors(ErrorCode.VALIDATION_FAILED,
                    List.of(new FieldViolation("body", FieldErrorCode.REQUIRED)));
        }
        List<FieldViolation> errors = new ArrayList<>();
        Optional<String> displayName = Optional.empty();
        Optional<String> language = Optional.empty();
        for (String field : patch.propertyNames()) {
            JsonNode value = patch.get(field);
            switch (field) {
                case "displayName" -> {
                    if (!value.isString()) {
                        errors.add(new FieldViolation(field, FieldErrorCode.INVALID_FORMAT));
                        continue;
                    }
                    String name = Normalizer.normalize(value.asString(), Normalizer.Form.NFC);
                    int length = name.codePointCount(0, name.length());
                    if (length < 1) {
                        errors.add(new FieldViolation(field, FieldErrorCode.TOO_SHORT));
                    } else if (length > 40) {
                        errors.add(new FieldViolation(field, FieldErrorCode.TOO_LONG));
                    } else if (CONTROL.matcher(name).find()) {
                        errors.add(new FieldViolation(field, FieldErrorCode.PATTERN));
                    } else {
                        displayName = Optional.of(name);
                    }
                }
                case "language" -> {
                    if (value.isString() && LANGUAGES.contains(value.asString())) {
                        language = Optional.of(value.asString());
                    } else {
                        errors.add(new FieldViolation(field, FieldErrorCode.INVALID_FORMAT));
                    }
                }
                default -> errors.add(new FieldViolation(field, FieldErrorCode.NOT_ALLOWED));
            }
        }
        if (!errors.isEmpty()) {
            throw ApiException.withErrors(ErrorCode.VALIDATION_FAILED, errors);
        }
        return new Change(displayName, language);
    }

    private record Change(Optional<String> displayName, Optional<String> language) {
    }

    /** {@code AccountDeletion}: deprecated fields, checked for format and otherwise ignored (ADR 0013). */
    record AccountDeletionRequest(UUID otpRequestId, @Size(max = 6) @Pattern(regexp = "^[0-9]{6}$") String code) {
    }
}
