package app.bughunt.admin;

import app.bughunt.identity.AccessIdentity;
import java.util.List;
import java.util.UUID;

/**
 * Public interface of the Admin module for the audit log (docs/modules/admin.md section 3). An administration write
 * served by another module, such as a review decision, records its entry here, inside its own transaction: the change
 * and its entry commit or roll back together.
 */
public interface AuditLog {

    /** Must run in the change's transaction, during an administration request. */
    void record(UUID actorId, AccessIdentity identity, Action action, UUID targetId, List<Change> changes,
            String reason);

    /** {@code AuditEvent.action}; each names its {@code targetType}. */
    enum Action {
        SETTINGS_UPDATE(Target.SETTINGS),
        ACCOUNT_UPDATE(Target.ACCOUNT),
        MISCONCEPTION_REVIEW(Target.MISCONCEPTION);

        private final Target target;

        Action(Target target) {
            this.target = target;
        }

        public Target target() {
            return target;
        }
    }

    enum Target { SETTINGS, ACCOUNT, MISCONCEPTION }

    /** {@code FieldChange}: one changed value, written as text. */
    record Change(String field, String before, String after) {
    }
}
