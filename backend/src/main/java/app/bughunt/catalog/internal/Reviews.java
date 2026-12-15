package app.bughunt.catalog.internal;

import app.bughunt.admin.AuditLog;
import app.bughunt.identity.AccessIdentity;
import app.bughunt.platform.ApiException;
import app.bughunt.platform.ErrorCode;
import app.bughunt.realtime.EventType;
import app.bughunt.realtime.Feed;
import app.bughunt.realtime.ResourceType;
import java.time.Clock;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import org.springframework.stereotype.Service;

/**
 * decideMisconceptionReview (docs/modules/misconceptions.md sections 2 and 5): APPROVE publishes, REJECT records the
 * reason. The decision, the author's signal and the audit entry share the idempotent transaction.
 */
@Service
class Reviews {

    private final Drafts drafts;
    private final Feed feed;
    private final AuditLog audit;
    private final Clock clock;

    Reviews(Drafts drafts, Feed feed, AuditLog audit, Clock clock) {
        this.drafts = drafts;
        this.feed = feed;
        this.audit = audit;
        this.clock = clock;
    }

    /** Order of checks: existence (404), status IN_REVIEW (409). Runs inside the idempotent transaction. */
    Drafts.Draft decide(UUID reviewerId, AccessIdentity identity, UUID id, boolean approved, String rejectionReason,
            String comment) {
        Drafts.Draft current = drafts.lockForReview(id).orElseThrow(() -> ApiException.of(ErrorCode.NOT_FOUND));
        if (!"IN_REVIEW".equals(current.status())) {
            throw ApiException.of(ErrorCode.MISCONCEPTION_NOT_IN_REVIEW);
        }
        drafts.decide(id, approved, rejectionReason, comment, clock.instant());
        Drafts.Draft decided = drafts.findForReview(id).orElseThrow();
        if (current.authorId() != null) {
            feed.publish(current.authorId(), EventType.MISCONCEPTION_REVIEW_DECIDED, ResourceType.MISCONCEPTION, id,
                    null, null);
        }
        List<AuditLog.Change> changes = new ArrayList<>();
        changes.add(new AuditLog.Change("status", current.status(), decided.status()));
        if (!Objects.equals(current.rejectionReason(), decided.rejectionReason())) {
            changes.add(new AuditLog.Change("rejectionReason", current.rejectionReason(), decided.rejectionReason()));
        }
        audit.record(reviewerId, identity, AuditLog.Action.MISCONCEPTION_REVIEW, id, changes, comment);
        return decided;
    }
}
