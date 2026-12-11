package app.bughunt.engine;

/** Outcome of one teaching turn (docs/05-ai-student-engine.md section 2). */
public sealed interface TurnResult {

    String promptVersion();

    /**
     * @param reaction     NEUTRAL, CONFUSED, CONFIDENT, INSISTS, or AHA when the belief was corrected
     * @param showsSymptom the reply applies the belief; exposed only in the debrief
     * @param corrected    the judge found that this explanation fixed the belief (only in CORRECTING)
     */
    record Completed(String text, String reaction, boolean showsSymptom, boolean corrected, String promptVersion)
            implements TurnResult {
    }

    /**
     * @param failureCode GENERATION_FAILED, GENERATION_TIMEOUT or REPLY_BLOCKED ({@code TurnFailure})
     */
    record Failed(String failureCode, String promptVersion) implements TurnResult {
    }
}
