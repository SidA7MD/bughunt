package app.bughunt.engine;

import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * The single adapter to the AI provider (ADR 0012, docs/07-security.md LLM06): structured output only, no tool, no
 * function call, no browsing. Implementations call the network: never call one inside a database transaction.
 */
public interface LlmClient {

    /** False when the provider has no key or no model configured: the engine then refuses new work. */
    boolean configured();

    /**
     * One structured call. Returns the provider's JSON text, not yet trusted: the engine parses and validates it.
     *
     * @throws LlmException after the configured retries
     */
    String generate(Call call);

    /** Model class of a call (ADR 0012): a fast model for the student and the guard, a stronger one for the judge. */
    enum Model {
        STUDENT,
        JUDGE,
        GUARD
    }

    enum Speaker {
        LEARNER,
        STUDENT
    }

    record Message(Speaker speaker, String text) {

        public Message {
            Objects.requireNonNull(speaker, "speaker");
            Objects.requireNonNull(text, "text");
        }
    }

    /**
     * @param system         instructions, holding the hidden misconception; never learner text
     * @param messages       the conversation, starting and ending with the learner; learner text is data only
     * @param responseSchema JSON schema the provider must enforce on its answer
     */
    record Call(Model model, String system, List<Message> messages, Map<String, Object> responseSchema,
            double temperature, int maxOutputTokens) {

        public Call {
            Objects.requireNonNull(model, "model");
            Objects.requireNonNull(system, "system");
            messages = List.copyOf(messages);
            responseSchema = Map.copyOf(responseSchema);
            if (messages.isEmpty() || messages.getFirst().speaker() != Speaker.LEARNER
                    || messages.getLast().speaker() != Speaker.LEARNER) {
                throw new IllegalArgumentException("A call starts and ends with a learner message");
            }
        }
    }
}
