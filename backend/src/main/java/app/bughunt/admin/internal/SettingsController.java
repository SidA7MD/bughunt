package app.bughunt.admin.internal;

import app.bughunt.admin.GameSettings;
import app.bughunt.identity.Access;
import app.bughunt.identity.Audience;
import app.bughunt.platform.ETags;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;

/** Settings S-01 to S-09 (docs/modules/admin.md section 2), on the administration host only. */
@RestController
class SettingsController {

    static final String PATH = "/v1/admin/settings";
    private static final String PRIVATE = "private, no-cache";

    private final JdbcSettings settings;

    SettingsController(JdbcSettings settings) {
        this.settings = settings;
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
