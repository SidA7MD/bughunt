package app.bughunt.engine;

import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Public interface of the Engine module (system design section 5.2): the student, the judge, the leak guard and input
 * screening. No database access and no transaction, which makes "no AI call in a transaction" structural.
 *
 * <p>Every answer of the provider is untrusted: parsed against its schema, checked for consistency and length; anything
 * else is a failure, never a guess (docs/07-security.md, API10 and LLM05).
 */
@Service
public class Engine {

    private static final Logger log = LoggerFactory.getLogger(Engine.class);
    private static final int MAX_REPLY_CHARS = 2000;
    private static final int MAX_OUTPUT_TOKENS = 4096;
    private static final double STUDENT_TEMPERATURE = 0.8;
    private static final double JUDGE_TEMPERATURE = 0.0;
    /** Control characters refused by the contract's text pattern; tab, new line and carriage return stay. */
    private static final Pattern REFUSED_CONTROLS = Pattern.compile("[\\u0000-\\u0008\\u000B\\u000C\\u000E-\\u001F\\u007F]");
    private static final List<String> REACTIONS = List.of("NEUTRAL", "CONFUSED", "CONFIDENT", "INSISTS");
    private static final Map<String, Set<String>> FEEDBACK = Map.of(
            "MATCH", Set.of("CORRECT"),
            "PARTIAL", Set.of("RIGHT_AREA_WRONG_BELIEF", "DESCRIBES_SYMPTOM_NOT_BELIEF"),
            "MISS", Set.of("TOO_VAGUE", "UNRELATED"));

    private final LlmClient llm;
    private final Prompts prompts;
    private final InputScreening screening;
    private final JsonMapper json;
    private final Clock clock;
    private final int breakerFailures;
    private final java.time.Duration breakerOpen;
    private int consecutiveFailures;
    private Instant openUntil = Instant.MIN;

    Engine(LlmClient llm, Prompts prompts, InputScreening screening, JsonMapper json, Clock clock,
            LlmProperties properties) {
        this.llm = llm;
        this.prompts = prompts;
        this.screening = screening;
        this.json = json;
        this.clock = clock;
        this.breakerFailures = properties.breakerFailures();
        this.breakerOpen = properties.breakerOpen();
    }

    /**
     * False when the provider is not configured or the circuit breaker is open: turns and diagnoses then answer 503
     * at once instead of accepting work that cannot be served (system design section 6.1).
     */
    public synchronized boolean available() {
        return llm.configured() && !clock.instant().isBefore(openUntil);
    }

    /** Learner text check before anything is stored (docs/05 section 5). No network call. */
    public boolean accepts(String learnerText) {
        return screening.screen(learnerText) == InputScreening.Verdict.ACCEPTED;
    }

    /**
     * One teaching turn (docs/05-ai-student-engine.md section 2). In CORRECTING the judge decides first whether the
     * explanation fixed the belief: if so the student shows the realisation ({@code AHA}) and the hunt resolves with
     * this reply, so no guard is needed; otherwise the reply goes through the leak guard, regenerated once with a
     * stricter rule after a leak, and blocked after a second one.
     */
    public TurnResult reply(StudentContext context) {
        notInTransaction();
        try {
            if (context.correcting() && corrected(context)) {
                Student draft = student(context, StudentMode.AHA);
                return new TurnResult.Completed(draft.text(), "AHA", draft.showsSymptom(), true, Prompts.STUDENT);
            }
            Student draft = student(context, StudentMode.NORMAL);
            if (leaks(context.belief(), draft.text())) {
                log.info("Leak guard blocked a draft ({}); regenerating with the stricter rule", Prompts.STUDENT);
                draft = student(context, StudentMode.STRICT);
                if (leaks(context.belief(), draft.text())) {
                    log.warn("Leak guard blocked the regenerated draft too ({}): reply blocked", Prompts.STUDENT);
                    return new TurnResult.Failed("REPLY_BLOCKED", Prompts.STUDENT);
                }
            }
            return new TurnResult.Completed(draft.text(), draft.reaction(), draft.showsSymptom(), false,
                    Prompts.STUDENT);
        } catch (LlmException e) {
            return new TurnResult.Failed(e.timeout() ? "GENERATION_TIMEOUT" : "GENERATION_FAILED", Prompts.STUDENT);
        } catch (UnusableAnswer e) {
            return new TurnResult.Failed("GENERATION_FAILED", Prompts.STUDENT);
        }
    }

    /** The judge's verdict on a diagnosis: one verdict and one consistent feedback code (docs/05 section 3). */
    public DiagnosisResult evaluate(HiddenBelief belief, String statement) {
        notInTransaction();
        try {
            String system = prompts.render(Prompts.JUDGE_DIAGNOSIS, Map.of(
                    "wrong_belief", belief.wrongBelief(),
                    "why_tempting", belief.whyTempting(),
                    "symptoms", bullets(belief.symptoms())));
            Map<String, Object> schema = object(Map.of(
                    "verdict", Map.of("type", "string", "enum", List.of("MATCH", "PARTIAL", "MISS")),
                    "feedback", Map.of("type", "string", "enum", List.of("CORRECT", "RIGHT_AREA_WRONG_BELIEF",
                            "DESCRIBES_SYMPTOM_NOT_BELIEF", "TOO_VAGUE", "UNRELATED"))),
                    List.of("verdict", "feedback"));
            JsonNode answer = call(new LlmClient.Call(LlmClient.Model.JUDGE, system,
                    List.of(new LlmClient.Message(LlmClient.Speaker.LEARNER, "Learner statement:\n" + statement)),
                    schema, JUDGE_TEMPERATURE, MAX_OUTPUT_TOKENS));
            String verdict = answer.path("verdict").asString("");
            String feedback = answer.path("feedback").asString("");
            if (!FEEDBACK.getOrDefault(verdict, Set.of()).contains(feedback)) {
                throw new UnusableAnswer();
            }
            return new DiagnosisResult.Evaluated(verdict, feedback);
        } catch (LlmException | UnusableAnswer e) {
            return new DiagnosisResult.Failed();
        }
    }

    private boolean corrected(StudentContext context) {
        HiddenBelief belief = context.belief();
        String system = prompts.render(Prompts.JUDGE_CORRECTION, Map.of(
                "wrong_belief", belief.wrongBelief(),
                "why_tempting", belief.whyTempting(),
                "correct_conception", belief.correctConception()));
        StringBuilder transcript = new StringBuilder("Conversation so far:\n");
        for (StudentContext.Exchange exchange : context.history()) {
            transcript.append("Learner: ").append(exchange.learnerMessage()).append('\n')
                    .append("Student: ").append(exchange.studentReply()).append('\n');
        }
        transcript.append("\nThe learner's latest explanation:\n").append(context.message());
        JsonNode answer = call(new LlmClient.Call(LlmClient.Model.JUDGE, system,
                List.of(new LlmClient.Message(LlmClient.Speaker.LEARNER, transcript.toString())),
                object(Map.of("corrected", Map.of("type", "boolean")), List.of("corrected")),
                JUDGE_TEMPERATURE, MAX_OUTPUT_TOKENS));
        JsonNode corrected = answer.path("corrected");
        if (!corrected.isBoolean()) {
            throw new UnusableAnswer();
        }
        return corrected.asBoolean();
    }

    private boolean leaks(HiddenBelief belief, String draft) {
        String system = prompts.render(Prompts.GUARD, Map.of(
                "wrong_belief", belief.wrongBelief(),
                "correct_conception", belief.correctConception()));
        JsonNode answer = call(new LlmClient.Call(LlmClient.Model.GUARD, system,
                List.of(new LlmClient.Message(LlmClient.Speaker.LEARNER, "Message to review:\n" + draft)),
                object(Map.of("leak", Map.of("type", "boolean")), List.of("leak")),
                JUDGE_TEMPERATURE, MAX_OUTPUT_TOKENS));
        JsonNode leak = answer.path("leak");
        if (!leak.isBoolean()) {
            throw new UnusableAnswer();
        }
        return leak.asBoolean();
    }

    private Student student(StudentContext context, StudentMode mode) {
        List<String> reactions = mode == StudentMode.AHA ? List.of("AHA") : REACTIONS;
        String system = prompts.render(Prompts.STUDENT, Map.of(
                "persona", context.personaName(),
                "topic", context.topicName(),
                "wrong_belief", context.belief().wrongBelief(),
                "why_tempting", context.belief().whyTempting(),
                "symptoms", bullets(context.belief().symptoms()),
                "difficulty_rule", StudentRules.difficulty(context.difficulty()),
                "phase_rule", StudentRules.phase(context.correcting(), mode == StudentMode.AHA),
                "language_rule", StudentRules.language(context.language(), context.codeSwitching()),
                "extra_rule", mode == StudentMode.STRICT ? StudentRules.STRICT : "",
                "reactions", StudentRules.reactions(reactions)));
        List<LlmClient.Message> messages = new ArrayList<>();
        for (StudentContext.Exchange exchange : context.history()) {
            messages.add(new LlmClient.Message(LlmClient.Speaker.LEARNER, exchange.learnerMessage()));
            messages.add(new LlmClient.Message(LlmClient.Speaker.STUDENT, exchange.studentReply()));
        }
        messages.add(new LlmClient.Message(LlmClient.Speaker.LEARNER, context.message()));
        Map<String, Object> schema = object(Map.of(
                        "reply", Map.of("type", "string"),
                        "reaction", Map.of("type", "string", "enum", reactions),
                        "showsSymptom", Map.of("type", "boolean")),
                List.of("reply", "reaction", "showsSymptom"));
        JsonNode answer = call(new LlmClient.Call(LlmClient.Model.STUDENT, system, messages, schema,
                STUDENT_TEMPERATURE, MAX_OUTPUT_TOKENS));
        String text = REFUSED_CONTROLS.matcher(answer.path("reply").asString("")).replaceAll("").strip();
        String reaction = answer.path("reaction").asString("");
        JsonNode symptom = answer.path("showsSymptom");
        if (text.isEmpty() || text.length() > MAX_REPLY_CHARS || !reactions.contains(reaction) || !symptom.isBoolean()) {
            throw new UnusableAnswer();
        }
        return new Student(text, reaction, symptom.asBoolean());
    }

    private JsonNode call(LlmClient.Call call) {
        String answer;
        try {
            answer = llm.generate(call);
        } catch (LlmException e) {
            recordFailure();
            throw e;
        }
        recordSuccess();
        try {
            JsonNode node = json.readTree(answer);
            if (!node.isObject()) {
                throw new UnusableAnswer();
            }
            return node;
        } catch (JacksonException e) {
            throw new UnusableAnswer();
        }
    }

    private synchronized void recordFailure() {
        consecutiveFailures++;
        if (consecutiveFailures >= breakerFailures) {
            openUntil = clock.instant().plus(breakerOpen);
            consecutiveFailures = 0;
            log.warn("AI provider circuit breaker open for {}", breakerOpen);
        }
    }

    private synchronized void recordSuccess() {
        consecutiveFailures = 0;
    }

    private static Map<String, Object> object(Map<String, Object> properties, List<String> required) {
        return Map.of("type", "object", "properties", properties, "required", required);
    }

    private static String bullets(List<String> lines) {
        StringBuilder out = new StringBuilder();
        for (String line : lines) {
            out.append("- ").append(line).append('\n');
        }
        return out.toString().stripTrailing();
    }

    private static void notInTransaction() {
        if (TransactionSynchronizationManager.isActualTransactionActive()) {
            throw new IllegalStateException("No AI call inside a database transaction (ADR 0003)");
        }
    }

    private enum StudentMode {
        NORMAL,
        STRICT,
        AHA
    }

    private record Student(String text, String reaction, boolean showsSymptom) {
    }

    /** An answer that does not match its schema or is inconsistent: a failure, never a guess. */
    private static final class UnusableAnswer extends RuntimeException {

        UnusableAnswer() {
            super(null, null, false, false);
        }
    }
}
