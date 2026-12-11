package app.bughunt.engine;

/**
 * A provider call that failed after its retries. Carries a short reason code, never provider text or prompt content.
 */
public class LlmException extends RuntimeException {

    private final boolean timeout;

    public LlmException(String reason, boolean timeout) {
        super(reason, null, false, false);
        this.timeout = timeout;
    }

    /** True when the last try ran out of time: the turn fails with GENERATION_TIMEOUT. */
    public boolean timeout() {
        return timeout;
    }
}
