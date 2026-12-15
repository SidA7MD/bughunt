package app.bughunt.admin.internal;

import app.bughunt.admin.GameSettings;
import app.bughunt.identity.Access;
import app.bughunt.identity.AccessIdentity;
import app.bughunt.identity.Audience;
import app.bughunt.identity.Caller;
import app.bughunt.platform.ETags;
import app.bughunt.platform.FieldErrorCode;
import app.bughunt.platform.FieldViolation;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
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
        long version = AdminPatches.version(ifMatch);
        AdminPatches.requireObject(patch);
        List<FieldViolation> errors = new ArrayList<>();
        Map<Setting, Long> values = new EnumMap<>(Setting.class);
        for (String name : patch.propertyNames()) {
            JsonNode value = patch.get(name);
            Setting setting = Setting.byField(name);
            if (name.equals(AdminPatches.REASON)) {
                continue;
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
        String reason = AdminPatches.reason(patch, errors);
        if (errors.isEmpty() && values.isEmpty()) {
            errors.add(new FieldViolation("body", FieldErrorCode.REQUIRED));
        }
        AdminPatches.failIfAny(errors);
        JdbcSettings.Revision updated = updates.update(caller.accountId(), identity, version, values, reason);
        return ResponseEntity.ok().eTag("\"" + updated.version() + "\"").header(HttpHeaders.CACHE_CONTROL, PRIVATE)
                .body(view(updated));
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
