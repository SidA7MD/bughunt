package app.bughunt.platform.web;

/**
 * Copy of an exception chain for logging: same types and stack frames, no messages.
 *
 * <p>An exception message can hold learner text, an e-mail address or misconception content, none of which may
 * reach a log line (docs/03-errors.md section 5). The type and the frames are enough to find the fault; the trace
 * id links the log line to the request.
 */
final class MessageFreeThrowable extends RuntimeException {

    private static final int MAX_DEPTH = 10;

    private MessageFreeThrowable(Throwable original, int depth) {
        super(original.getClass().getName(),
                original.getCause() != null && depth < MAX_DEPTH
                        ? new MessageFreeThrowable(original.getCause(), depth + 1)
                        : null,
                false, true);
        setStackTrace(original.getStackTrace());
    }

    static MessageFreeThrowable of(Throwable original) {
        return new MessageFreeThrowable(original, 0);
    }

    /** Only the original type: the class name of this copy would be noise in the log. */
    @Override
    public String toString() {
        return getMessage();
    }
}
