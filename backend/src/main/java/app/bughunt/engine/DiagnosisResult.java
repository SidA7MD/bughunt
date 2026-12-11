package app.bughunt.engine;

/** The judge's verdict on a diagnosis: codes only, never text (ADR 0005, docs/05-ai-student-engine.md section 3). */
public sealed interface DiagnosisResult {

    /**
     * @param verdict      MATCH, PARTIAL or MISS
     * @param feedbackCode one code consistent with the verdict ({@code DiagnosisFeedback})
     */
    record Evaluated(String verdict, String feedbackCode) implements DiagnosisResult {
    }

    /** The evaluation failed: the diagnosis is FAILED and does not use an attempt. */
    record Failed() implements DiagnosisResult {
    }
}
