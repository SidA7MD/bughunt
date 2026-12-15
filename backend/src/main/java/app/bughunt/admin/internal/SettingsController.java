package app.bughunt.admin.internal;

import app.bughunt.admin.GameSettings;
import app.bughunt.identity.Access;
import app.bughunt.identity.AccessIdentity;
import app.bughunt.identity.Audience;
import app.bughunt.identity.Caller;
import app.bughunt.platform.ApiException;
import app.bughunt.platform.ETags;
import app.bughunt.platform.ErrorCode;
import app.bughunt.platform.FieldErrorCode;
import app.bughunt.platform.FieldViolation;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.databind.JsonNode;

/** Settings S-01 to S-09 (docs/modules/admin.md section 2), on the administration host only. */
@RestController
class SettingsController {

    static final String PATH = "/v1/admin/settings";
    private static final String PRIVATE = "private, no-cache";
    private static final Pattern ETAG = Pattern.compile("^\"([0-9]{1,18})\"$");
    private static final Pattern TEXT = Pattern.compile("^[^\\u0000-\\u0008\\u000B\\u000C\\u000E-\\u001F\\u007F]*$");
    private static final String REASON = "reason";

    private final JdbcSettings settings;
    private final SettingsUpdates updates;

    SettingsController(JdbcSettings settings, SettingsUpdates updates) {
        this.settings = settings;
        this.updates = updates;
    }

    @GetMapping(PATH)
    @Access(Audience.ADMIN)
    ResponseEntity<SettingsView> getSettings(
            @RequestHeader(name = HttpHeaders.IF_NONE_MATCH, required = false) String ifNoneMatch) {
        JdbcSettings.Revision revision = settings.revision();
        String etag = "\"" + revision.version() + "\"";
        if (ETags.matches(ifNoneMatch, etag)) {
            return ResponseEntity.status(HttpStatus.NOT_MODIFIED).eTag(etag).build();
        }
        return ResponseEntity.ok().eTag(etag).header(HttpHeaders.CACHE_CONTROL, PRIVATE).body(view(revision));
    }

    /** JSON Merge Patch (RFC 7396) with a required reason; audited. */
    @PatchMapping(path = PATH, consumes = "application/merge-patch+json")
    @Access(Audience.ADMIN)
    ResponseEntity<SettingsView> updateSettings(Caller caller, AccessIdentity identity,
            @RequestHeader(HttpHeaders.IF_MATCH) String ifMatch, @RequestBody JsonNode patch) {
        Matcher version = ETAG.matcher(ifMatch.strip());
        if (!version.matches() || !patch.isObject()) {
            throw ApiException.of(ErrorCode.MALFORMED_REQUEST);
        }
        List<FieldViolation> errors = new ArrayList<>();
        Map<Setting, Long> values = new EnumMap<>(Setting.class);
        String reason = null;
        for (String name : patch.propertyNames()) {
            JsonNode value = patch.get(name);
            Setting setting = Setting.byField(name);
            if (name.equals(REASON)) {
                reason = reason(value, errors);
            } else if (setting == null) {
                errors.add(new FieldViolation(name, FieldErrorCode.NOT_ALLOWED));
            } else if (value.isNull()) {
                errors.add(new FieldViolation(name, FieldErrorCode.REQUIRED));
            } else if (!value.isIntegralNumber()) {
                errors.add(new FieldViolation(name, FieldErrorCode.INVALID_FORMAT));
            } else {
                // Beyond a long it is out of bounds anyway: the bounds check reports it.
                values.put(setting, value.canConvertToLong() ? value.longValue() : Long.MAX_VALUE);
            }
        }
        if (!patch.has(REASON)) {
            errors.add(new FieldViolation(REASON, FieldErrorCode.REQUIRED));
        }
        if (errors.isEmpty() && values.isEmpty()) {
            errors.add(new FieldViolation("body", FieldErrorCode.REQUIRED));
        }
        if (!errors.isEmpty()) {
            throw ApiException.withErrors(ErrorCode.VALIDATION_FAILED, errors);
        }
        JdbcSettings.Revision updated = updates.update(caller.accountId(), identity,
                Long.parseLong(version.group(1)), values, reason);
        return ResponseEntity.ok().eTag("\"" + updated.version() + "\"").header(HttpHeaders.CACHE_CONTROL, PRIVATE)
                .body(view(updated));
    }

    private static String reason(JsonNode value, List<FieldViolation> errors) {
        if (value.isNull()) {
            errors.add(new FieldViolation(REASON, FieldErrorCode.REQUIRED));
        } else if (!value.isString()) {
            errors.add(new FieldViolation(REASON, FieldErrorCode.INVALID_FORMAT));
        } else if (value.asString().length() < 5) {
            errors.add(new FieldViolation(REASON, FieldErrorCode.TOO_SHORT));
        } else if (value.asString().length() > 500) {
            errors.add(new FieldViolation(REASON, FieldErrorCode.TOO_LONG));
        } else if (!TEXT.matcher(value.asString()).matches()) {
            errors.add(new FieldViolation(REASON, FieldErrorCode.PATTERN));
        } else {
            return value.asString();
        }
        return null;
    }

    static SettingsView view(JdbcSettings.Revision revision) {
        GameSettings v = revision.values();
        return new SettingsView(v.turnLimit(), v.diagnosisAttemptLimit(), v.hintLimit(), v.inactivityExpiryMinutes(),
                v.dailyHuntQuota(), v.hintPenaltyPoints(), v.dailyTurnQuota(), v.classMemberLimit(),
                v.maxActiveHunts(),
                DateTimeFormatter.ISO_INSTANT.format(revision.updatedAt().truncatedTo(ChronoUnit.SECONDS)),
                revision.version());
    }

    /** {@code Settings}. */
    record SettingsView(int turnLimit, int diagnosisAttemptLimit, int hintLimit, int inactivityExpiryMinutes,
            int dailyHuntQuota, int hintPenaltyPoints, int dailyTurnQuota, int classMemberLimit, int maxActiveHunts,
            String updatedAt, long version) {
    }
}
