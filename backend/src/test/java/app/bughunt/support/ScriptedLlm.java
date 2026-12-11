package app.bughunt.support;

import app.bughunt.engine.LlmClient;
import app.bughunt.engine.LlmException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.function.Function;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;

/**
 * A deterministic AI provider for tests: no network, no key. Each role answers from a script the test sets; the
 * defaults give an ordinary game (a student reply showing the belief, no leak, a MISS, not corrected).
 *
 * <p>Tests share one instance per Spring context: each test calls {@link #reset()} first.
 */
public final class ScriptedLlm implements LlmClient {

    public static final String STUDENT_REPLY = "Hmm, I am not sure, can you give me an example?";

    private volatile boolean configured = true;
    private volatile Function<Call, String> student;
    private volatile Function<Call, String> guard;
    private volatile Function<Call, String> diagnosisJudge;
    private volatile Function<Call, String> correctionJudge;
    private volatile CountDownLatch gate;
    private final List<Call> calls = Collections.synchronizedList(new ArrayList<>());

    public ScriptedLlm() {
        reset();
    }

    public void reset() {
        configured = true;
        student = call -> studentJson(STUDENT_REPLY, "CONFUSED", true);
        guard = call -> "{\"leak\":false}";
        diagnosisJudge = call -> "{\"verdict\":\"MISS\",\"feedback\":\"TOO_VAGUE\"}";
        correctionJudge = call -> "{\"corrected\":false}";
        gate = null;
        calls.clear();
    }

    public static String studentJson(String reply, String reaction, boolean showsSymptom) {
        return "{\"reply\":\"" + reply.replace("\\", "\\\\").replace("\"", "\\\"") + "\",\"reaction\":\"" + reaction
                + "\",\"showsSymptom\":" + showsSymptom + "}";
    }

    public void configured(boolean value) {
        configured = value;
    }

    public void student(Function<Call, String> script) {
        student = script;
    }

    public void guard(Function<Call, String> script) {
        guard = script;
    }

    public void verdict(String verdict, String feedback) {
        diagnosisJudge = call -> "{\"verdict\":\"" + verdict + "\",\"feedback\":\"" + feedback + "\"}";
    }

    public void diagnosisJudge(Function<Call, String> script) {
        diagnosisJudge = script;
    }

    public void corrected(boolean value) {
        correctionJudge = call -> "{\"corrected\":" + value + "}";
    }

    public void failEverything() {
        Function<Call, String> failing = call -> {
            throw new LlmException("SCRIPTED", false);
        };
        student = failing;
        guard = failing;
        diagnosisJudge = failing;
        correctionJudge = failing;
    }

    /** Every call waits until {@link #open()}: keeps a turn or diagnosis PENDING as long as a test needs. */
    public void hold() {
        gate = new CountDownLatch(1);
    }

    public void open() {
        CountDownLatch current = gate;
        if (current != null) {
            current.countDown();
        }
    }

    public List<Call> calls() {
        synchronized (calls) {
            return List.copyOf(calls);
        }
    }

    @Override
    public boolean configured() {
        return configured;
    }

    @Override
    public String generate(Call call) {
        calls.add(call);
        CountDownLatch current = gate;
        if (current != null) {
            try {
                if (!current.await(30, TimeUnit.SECONDS)) {
                    throw new LlmException("SCRIPTED_GATE_TIMEOUT", true);
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new LlmException("INTERRUPTED", false);
            }
        }
        return switch (call.model()) {
            case STUDENT -> student.apply(call);
            case GUARD -> guard.apply(call);
            case JUDGE -> call.responseSchema().toString().contains("corrected")
                    ? correctionJudge.apply(call) : diagnosisJudge.apply(call);
        };
    }

    /** Replaces the real provider in every integration test context. */
    @TestConfiguration(proxyBeanMethods = false)
    public static class Config {

        @Bean
        @Primary
        ScriptedLlm scriptedLlm() {
            return new ScriptedLlm();
        }
    }
}
