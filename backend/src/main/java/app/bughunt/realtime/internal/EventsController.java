package app.bughunt.realtime.internal;

import app.bughunt.identity.Access;
import app.bughunt.identity.Audience;
import app.bughunt.identity.Caller;
import app.bughunt.platform.ApiException;
import app.bughunt.platform.ErrorCode;
import app.bughunt.platform.FieldErrorCode;
import app.bughunt.platform.FieldViolation;
import java.util.List;
import java.util.regex.Pattern;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

/** streamEvents (SSE) and syncEvents: signals only, the client reloads through REST (ADR 0004). */
@RestController
class EventsController {

    private static final Pattern LAST_EVENT_ID = Pattern.compile("^[0-9]{1,16}$");
    private static final long MAX_SEQUENCE = 9_007_199_254_740_991L;

    private final StreamHub hub;
    private final FeedStore feed;

    EventsController(StreamHub hub, FeedStore feed) {
        this.hub = hub;
        this.feed = feed;
    }

    @GetMapping("/v1/events")
    @Access(Audience.ANY)
    ResponseEntity<SseEmitter> streamEvents(Caller caller,
            @RequestHeader(name = "Last-Event-ID", required = false) String lastEventId) {
        Long resumeAfter = null;
        if (lastEventId != null) {
            if (!LAST_EVENT_ID.matcher(lastEventId).matches()) {
                throw ApiException.of(ErrorCode.MALFORMED_REQUEST);
            }
            resumeAfter = Long.parseLong(lastEventId);
        }
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .header("X-Accel-Buffering", "no")
                .body(hub.open(caller, resumeAfter));
    }

    /** Events after {@code since}. Before the retention horizon, {@code resyncRequired}: the client reloads everything. */
    @GetMapping("/v1/sync")
    @Access(Audience.ANY)
    ResponseEntity<SyncPage> syncEvents(Caller caller, @RequestParam(defaultValue = "0") long since,
            @RequestParam(defaultValue = "100") int limit) {
        if (since < 0 || since > MAX_SEQUENCE) {
            throw invalid("since");
        }
        if (limit < 1 || limit > 200) {
            throw invalid("limit");
        }
        long purgedThrough = feed.purgedThrough(caller.accountId());
        boolean resync = since < purgedThrough;
        List<FeedStore.Signal> events = feed.after(caller.accountId(), resync ? purgedThrough : since, limit + 1);
        boolean hasMore = events.size() > limit;
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .body(new SyncPage(hasMore ? events.subList(0, limit) : events, hasMore, resync));
    }

    private static ApiException invalid(String field) {
        return ApiException.withErrors(ErrorCode.VALIDATION_FAILED,
                List.of(new FieldViolation(field, FieldErrorCode.OUT_OF_RANGE)));
    }

    /** {@code SyncPage} of the contract. */
    record SyncPage(List<FeedStore.Signal> events, boolean hasMore, boolean resyncRequired) {
    }
}
