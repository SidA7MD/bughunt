package app.bughunt.reporting.internal;

import app.bughunt.identity.Access;
import app.bughunt.identity.Audience;
import app.bughunt.identity.Caller;
import app.bughunt.platform.ETags;
import java.time.Clock;
import java.util.UUID;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.databind.json.JsonMapper;

/**
 * {@code getMyReport} (BR-10). A personal resource read after every resolved hunt: cached by the client and
 * revalidated with an {@code ETag} taken from the content, the generation time excepted (docs/01-conventions.md
 * section 9).
 */
@RestController
class ReportController {

    private static final String PRIVATE = "private, no-cache";

    private final Report report;
    private final JsonMapper json;
    private final Clock clock;

    ReportController(Report report, JsonMapper json, Clock clock) {
        this.report = report;
        this.json = json;
        this.clock = clock;
    }

    @GetMapping("/v1/me/report")
    @Access(Audience.LEARNER)
    ResponseEntity<Report.LearnerReport> getMyReport(Caller caller,
            @RequestParam(required = false) UUID subjectId,
            @RequestHeader(name = HttpHeaders.IF_NONE_MATCH, required = false) String ifNoneMatch) {
        Report.Body body = report.of(caller.accountId(), subjectId);
        String etag = ETags.of(json.writeValueAsBytes(body));
        if (ETags.matches(ifNoneMatch, etag)) {
            return ResponseEntity.status(HttpStatus.NOT_MODIFIED).eTag(etag).header(HttpHeaders.CACHE_CONTROL, PRIVATE)
                    .build();
        }
        return ResponseEntity.ok().eTag(etag).header(HttpHeaders.CACHE_CONTROL, PRIVATE)
                .body(Report.LearnerReport.of(body, clock.instant()));
    }
}
