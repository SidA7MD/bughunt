package app.bughunt.classes.internal;

import app.bughunt.identity.Access;
import app.bughunt.identity.Audience;
import app.bughunt.identity.Caller;
import app.bughunt.identity.DisplayNames;
import app.bughunt.platform.ApiException;
import app.bughunt.platform.Cursors;
import app.bughunt.platform.ErrorCode;
import app.bughunt.platform.FieldErrorCode;
import app.bughunt.platform.FieldViolation;
import app.bughunt.platform.Idempotency;
import app.bughunt.platform.StoredResponse;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.time.Clock;
import java.time.Instant;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.databind.json.JsonMapper;

/**
 * Classes operations (docs/modules/reports-and-classes.md section 1). An instructor sees only their own classes; a
 * learner only their own memberships. Anything else answers 404.
 */
@RestController
class ClassController {

    private static final String CLASSES = "/v1/instructor/classes";
    private static final String MEMBERSHIPS = "/v1/me/class-memberships";
    private static final String NO_STORE = "no-store";
    private static final String LINE = "^[^\\u0000-\\u001F\\u007F]*$";
    private static final int DEFAULT_LIMIT = 20;
    private static final int MAX_LIMIT = 50;

    private final ClassService classes;
    private final ClassStore store;
    private final DisplayNames names;
    private final Idempotency idempotency;
    private final Cursors cursors;
    private final JsonMapper json;
    private final Clock clock;

    ClassController(ClassService classes, ClassStore store, DisplayNames names, Idempotency idempotency,
            Cursors cursors, JsonMapper json, Clock clock) {
        this.classes = classes;
        this.store = store;
        this.names = names;
        this.idempotency = idempotency;
        this.cursors = cursors;
        this.json = json;
        this.clock = clock;
    }

    @PostMapping(CLASSES)
    @Access(Audience.INSTRUCTOR)
    ResponseEntity<String> createClass(Caller caller, @RequestHeader("Idempotency-Key") UUID key,
            @Valid @RequestBody ClassCreate body) {
        byte[] fingerprint = Idempotency.fingerprint("POST", CLASSES, json.writeValueAsBytes(body));
        StoredResponse response = idempotency.execute(caller.accountId(), key, fingerprint, () -> {
            ClassStore.ClassRow row = classes.create(caller.accountId(), body.name());
            return StoredResponse.of(201, CLASSES + "/" + row.id(), json.writeValueAsString(view(row)));
        });
        return response.toResponseEntity();
    }

    @GetMapping(CLASSES)
    @Access(Audience.INSTRUCTOR)
    ResponseEntity<Page<ClassView>> listMyClasses(Caller caller, @RequestParam(required = false) Integer limit,
            @RequestParam(required = false) String cursor) {
        int size = limit(limit);
        String context = "classes:" + caller.accountId();
        ClassStore.Position after = cursor == null ? null : position(cursors.decode(context, cursor));
        List<ClassStore.ClassRow> rows = store.page(caller.accountId(), after, size + 1);
        String next = null;
        if (rows.size() > size) {
            rows = rows.subList(0, size);
            ClassStore.ClassRow last = rows.getLast();
            next = cursors.encode(context, encode(last.createdAt(), last.id()));
        }
        return ResponseEntity.ok().header(HttpHeaders.CACHE_CONTROL, NO_STORE)
                .body(new Page<>(rows.stream().map(ClassController::view).toList(), next));
    }

    @GetMapping(CLASSES + "/{classId}")
    @Access(Audience.INSTRUCTOR)
    ResponseEntity<ClassView> getClass(Caller caller, @PathVariable UUID classId) {
        return ResponseEntity.ok().header(HttpHeaders.CACHE_CONTROL, NO_STORE).body(view(own(caller, classId)));
    }

    @GetMapping(CLASSES + "/{classId}/report")
    @Access(Audience.INSTRUCTOR)
    ResponseEntity<ClassReport> getClassReport(Caller caller, @PathVariable UUID classId) {
        ClassService.Report report = classes.report(own(caller, classId));
        return ResponseEntity.ok().header(HttpHeaders.CACHE_CONTROL, NO_STORE)
                .body(new ClassReport(report.classId(), time(clock.instant()), report.memberCount(),
                        report.consentingMemberCount(), report.misconceptions(), report.learners()));
    }

    /** The membership has no address of its own: it is read through listMyClassMemberships. */
    @PostMapping(MEMBERSHIPS)
    @Access(Audience.LEARNER)
    ResponseEntity<String> joinClass(Caller caller, @RequestHeader("Idempotency-Key") UUID key,
            @Valid @RequestBody ClassMembershipCreate body) {
        byte[] fingerprint = Idempotency.fingerprint("POST", MEMBERSHIPS, json.writeValueAsBytes(body));
        StoredResponse response = idempotency.execute(caller.accountId(), key, fingerprint, () -> {
            ClassStore.MembershipRow membership = classes.join(caller.accountId(), body.joinCode(),
                    body.consentToShareResults());
            return StoredResponse.of(201, null, json.writeValueAsString(memberships(List.of(membership)).getFirst()));
        });
        return response.toResponseEntity();
    }

    @GetMapping(MEMBERSHIPS)
    @Access(Audience.LEARNER)
    ResponseEntity<Page<Membership>> listMyClassMemberships(Caller caller,
            @RequestParam(required = false) Integer limit, @RequestParam(required = false) String cursor) {
        int size = limit(limit);
        String context = "memberships:" + caller.accountId();
        ClassStore.Position after = cursor == null ? null : position(cursors.decode(context, cursor));
        List<ClassStore.MembershipRow> rows = store.memberships(caller.accountId(), after, size + 1);
        String next = null;
        if (rows.size() > size) {
            rows = rows.subList(0, size);
            ClassStore.MembershipRow last = rows.getLast();
            next = cursors.encode(context, encode(last.joinedAt(), last.id()));
        }
        return ResponseEntity.ok().header(HttpHeaders.CACHE_CONTROL, NO_STORE)
                .body(new Page<>(memberships(rows), next));
    }

    @DeleteMapping(MEMBERSHIPS + "/{membershipId}")
    @Access(Audience.LEARNER)
    ResponseEntity<Void> leaveClass(Caller caller, @PathVariable UUID membershipId) {
        classes.leave(caller.accountId(), membershipId);
        return ResponseEntity.noContent().header(HttpHeaders.CACHE_CONTROL, NO_STORE).build();
    }

    private ClassStore.ClassRow own(Caller caller, UUID classId) {
        return store.find(classId, caller.accountId()).orElseThrow(() -> ApiException.of(ErrorCode.NOT_FOUND));
    }

    private List<Membership> memberships(List<ClassStore.MembershipRow> rows) {
        Map<UUID, String> instructors = names.of(rows.stream().map(ClassStore.MembershipRow::instructorId).toList());
        return rows.stream()
                .map(m -> new Membership(m.id(), m.classId(), m.className(), instructors.get(m.instructorId()),
                        m.consentToShare(), time(m.joinedAt())))
                .toList();
    }

    private static ClassView view(ClassStore.ClassRow row) {
        return new ClassView(row.id(), row.name(), row.joinCode(), row.memberCount(), row.memberLimit(),
                time(row.createdAt()));
    }

    private static String encode(Instant at, UUID id) {
        return ChronoUnit.MICROS.between(Instant.EPOCH, at) + "|" + id;
    }

    private static ClassStore.Position position(String text) {
        int separator = text.indexOf('|');
        try {
            return new ClassStore.Position(Instant.EPOCH.plus(Long.parseLong(text.substring(0, separator)),
                    ChronoUnit.MICROS), UUID.fromString(text.substring(separator + 1)));
        } catch (RuntimeException e) {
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

    private static String time(Instant instant) {
        return DateTimeFormatter.ISO_INSTANT.format(instant.truncatedTo(ChronoUnit.SECONDS));
    }

    /** {@code ClassCreate}. */
    record ClassCreate(@NotNull @Size(min = 1, max = 80) @Pattern(regexp = LINE) String name) {
    }

    /** {@code ClassMembershipCreate}. */
    record ClassMembershipCreate(
            @NotNull @Pattern(regexp = "^[A-HJ-NP-Z2-9]{6}$") String joinCode,
            @NotNull Boolean consentToShareResults) {
    }

    /** {@code Class}. */
    record ClassView(UUID id, String name, String joinCode, int memberCount, int memberLimit, String createdAt) {
    }

    /** {@code ClassMembership}. */
    record Membership(UUID id, UUID classId, String className, String instructorDisplayName,
            boolean consentToShareResults, String joinedAt) {
    }

    /** {@code ClassReport}. */
    record ClassReport(UUID classId, String generatedAt, int memberCount, int consentingMemberCount,
            List<ClassService.Stat> misconceptions, List<ClassService.LearnerTotals> learners) {
    }

    record Page<T>(List<T> items, String nextCursor) {
    }
}
