package app.bughunt.admin.internal;

import app.bughunt.admin.AuditLog;
import app.bughunt.identity.Access;
import app.bughunt.identity.Audience;
import app.bughunt.platform.ApiException;
import app.bughunt.platform.Cursors;
import app.bughunt.platform.ErrorCode;
import app.bughunt.platform.FieldErrorCode;
import app.bughunt.platform.FieldViolation;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** The audit log, newest first (docs/modules/admin.md section 1). Reading it is not audited. */
@RestController
class AuditController {

    private static final String CURSOR_CONTEXT = "audit-events";
    private static final int DEFAULT_LIMIT = 20;
    private static final int MAX_LIMIT = 50;

    private final Audit audit;
    private final Cursors cursors;

    AuditController(Audit audit, Cursors cursors) {
        this.audit = audit;
        this.cursors = cursors;
    }

    @GetMapping("/v1/admin/audit-events")
    @Access(Audience.ADMIN)
    ResponseEntity<Page> listAuditEvents(@RequestParam(required = false) Integer limit,
            @RequestParam(required = false) String cursor) {
        int size = limit(limit);
        Long before = cursor == null ? null : sequence(cursors.decode(CURSOR_CONTEXT, cursor));
        List<Audit.Entry> rows = audit.page(before, size + 1);
        String next = null;
        if (rows.size() > size) {
            rows = rows.subList(0, size);
            next = cursors.encode(CURSOR_CONTEXT, Long.toString(rows.getLast().sequence()));
        }
        return ResponseEntity.ok().header(HttpHeaders.CACHE_CONTROL, "no-store")
                .body(new Page(rows.stream().map(AuditController::view).toList(), next));
    }

    private static Event view(Audit.Entry entry) {
        return new Event(entry.id(), entry.sequence(),
                DateTimeFormatter.ISO_INSTANT.format(entry.occurredAt().truncatedTo(ChronoUnit.SECONDS)),
                entry.actorId(), entry.action().name(), entry.action().target().name(), entry.targetId(),
                entry.changes(), entry.reason(), entry.traceId(), entry.hash());
    }

    private static long sequence(String position) {
        try {
            long sequence = Long.parseLong(position);
            if (sequence < 1) {
                throw new NumberFormatException();
            }
            return sequence;
        } catch (NumberFormatException e) {
            throw invalid("cursor", FieldErrorCode.INVALID_FORMAT);
        }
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

    private static ApiException invalid(String field, FieldErrorCode code) {
        return ApiException.withErrors(ErrorCode.VALIDATION_FAILED, List.of(new FieldViolation(field, code)));
    }

    /** {@code AuditEvent}: the Access identity stays in the database, it is not part of the view. */
    record Event(UUID id, long sequence, String occurredAt, UUID actorId, String action, String targetType,
            UUID targetId, List<AuditLog.Change> changes, String reason, String traceId, String hash) {
    }

    /** {@code AuditEventPage}. */
    record Page(List<Event> items, String nextCursor) {
    }
}
