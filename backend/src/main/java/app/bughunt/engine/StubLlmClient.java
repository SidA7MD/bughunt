package app.bughunt.engine;

import java.time.Duration;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * A provider without network, chosen only by {@code bughunt.llm.provider=stub}: for the load test and the check after a
 * deployment (system design sections 13.2 and 14), where the Gemini free tier cannot serve (ADR 0014). Never the default.
 *
 * <p>Answers are fixed and never quote the hidden belief, so the stub cannot leak it:
 * <ul>
 * <li>student: a neutral question, or the realisation when only {@code AHA} is allowed;</li>
 * <li>leak guard: no leak;</li>
 * <li>diagnosis judge: {@code MATCH} when the statement contains {@value #MATCH_MARKER}, otherwise {@code PARTIAL};</li>
 * <li>correction judge: corrected when the explanation contains {@value #FIXED_MARKER}.</li>
 * </ul>
 * The markers let a scripted player walk a whole hunt: teach, diagnose (partial, then match), correct, AHA.
 */
final class StubLlmClient implements LlmClient {

    static final String MATCH_MARKER = "[stub-match]";
    static final String FIXED_MARKER = "[stub-fixed]";
    static final String STUDENT_REPLY = "Hmm, I am not sure I follow. Can you show me an example?";
    static final String AHA_REPLY = "Oh! Now I see where I went wrong. Thank you!";

    private static final Logger log = LoggerFactory.getLogger(StubLlmClient.class);

    private final Duration latency;

    StubLlmClient(Duration latency) {
        this.latency = latency == null ? Duration.ZERO : latency;
        log.warn("AI provider is the stub: fixed answers, no model. Load tests and deployment checks only.");
    }

    @Override
    public boolean configured() {
        return true;
    }

    @Override
    public String generate(Call call) {
        pause();
        Map<?, ?> properties = call.responseSchema().get("properties") instanceof Map<?, ?> map ? map : Map.of();
        String latest = call.messages().getLast().text().toLowerCase(Locale.ROOT);
        if (properties.containsKey("reply")) {
            return onlyAha(properties)
                    ? "{\"reply\":\"" + AHA_REPLY + "\",\"reaction\":\"AHA\",\"showsSymptom\":false}"
                    : "{\"reply\":\"" + STUDENT_REPLY + "\",\"reaction\":\"CONFUSED\",\"showsSymptom\":true}";
        }
        if (properties.containsKey("leak")) {
            return "{\"leak\":false}";
        }
        if (properties.containsKey("verdict")) {
            return latest.contains(MATCH_MARKER)
                    ? "{\"verdict\":\"MATCH\",\"feedback\":\"CORRECT\"}"
                    : "{\"verdict\":\"PARTIAL\",\"feedback\":\"RIGHT_AREA_WRONG_BELIEF\"}";
        }
        if (properties.containsKey("corrected")) {
            return "{\"corrected\":" + latest.contains(FIXED_MARKER) + "}";
        }
        throw new LlmException("STUB_UNKNOWN_SCHEMA", false);
    }

    private static boolean onlyAha(Map<?, ?> properties) {
        return properties.get("reaction") instanceof Map<?, ?> reaction && List.of("AHA").equals(reaction.get("enum"));
    }

    private void pause() {
        if (latency.isZero() || latency.isNegative()) {
            return;
        }
        try {
            Thread.sleep(latency);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new LlmException("STUB_INTERRUPTED", false);
        }
    }
}
