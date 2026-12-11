package app.bughunt.realtime;

import java.util.UUID;

/**
 * Public interface of the Realtime module: write a signal for an account (docs/06-realtime.md section 4).
 *
 * <p>Must be called inside the business transaction that makes the change. The row and its {@code pg_notify} commit
 * with it, or vanish with it: a rolled-back change never produces a signal.
 */
public interface Feed {

    /**
     * @param parentId        the hunt of a turn or diagnosis, otherwise null
     * @param resourceVersion the hunt version after the change for hunt-level signals, otherwise null
     * @return the sequence of the signal for this account
     */
    long publish(UUID accountId, EventType type, ResourceType resourceType, UUID resourceId, UUID parentId,
            Integer resourceVersion);
}
