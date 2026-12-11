package app.bughunt.platform;

import java.util.UUID;

/**
 * Runs the outbox jobs of one kind. Implemented by the module that queued them; called by the worker outside any
 * transaction, so a handler may call the AI provider and then write its result in a short transaction of its own.
 */
public interface OutboxJobHandler {

    String kind();

    /** Does the work. An exception leaves the job to be tried again later, up to the attempt limit. */
    void handle(Job job);

    /** Called once when the last attempt failed: the handler records the failure for the user. */
    void exhausted(Job job);

    /**
     * @param attempt 1 for the first try
     */
    record Job(UUID id, String kind, String key, String payload, int attempt) {
    }
}
