package app.bughunt.engine;

import static org.assertj.core.api.Assertions.assertThat;

import app.bughunt.support.MutableClock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Function;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

/**
 * The engine against a scripted provider: provider answers are untrusted and anything off-schema is a failure
 * (docs/07-security.md, API10), the guard runs on every draft, the judge returns codes only.
 */
class EngineTest {

    private static final HiddenBelief BELIEF = new HiddenBelief("Assignment copies the list",
            "Writing b = a with a list makes b an independent copy.", "b = a makes both names refer to one list.",
            "Reassigning numbers never affects the other name.", List.of("Predicts a unchanged after b.append(4)"));

    private final MutableClock clock = new MutableClock(Instant.parse("2026-12-11T10:00:00Z"));
    private final List<LlmClient.Call> calls = new ArrayList<>();

    @Test
    void replies_after_the_guard_with_the_belief_in_the_instructions_only() {
        Engine engine = engine(call -> switch (call.model()) {
            case STUDENT -> "{\"reply\":\"I think a stays [1, 2, 3].\",\"reaction\":\"CONFIDENT\",\"showsSymptom\":true}";
            case GUARD -> "{\"leak\":false}";
            case JUDGE -> throw new AssertionError("No judge in ACTIVE");
        });

        TurnResult result = engine.reply(context(false, "What is a after b.append(4)?"));

        assertThat(result).isEqualTo(new TurnResult.Completed("I think a stays [1, 2, 3].", "CONFIDENT", true, false,
                "student.v1"));
        LlmClient.Call student = calls.getFirst();
        assertThat(student.system()).contains(BELIEF.wrongBelief()).contains("You are Yassine")
                .contains("Variables and references");
        assertThat(student.messages()).extracting(LlmClient.Message::text)
                .containsExactly("Earlier question", "Earlier reply", "What is a after b.append(4)?");
        assertThat(calls.get(1).model()).isEqualTo(LlmClient.Model.GUARD);
        assertThat(calls.get(1).messages().getFirst().text()).contains("I think a stays [1, 2, 3].");
    }

    @Test
    void a_corrected_belief_gives_aha_without_the_guard() {
        Engine engine = engine(call -> switch (call.model()) {
            case JUDGE -> "{\"corrected\":true}";
            case STUDENT -> "{\"reply\":\"Oh, both names are the same list!\",\"reaction\":\"AHA\","
                    + "\"showsSymptom\":false}";
            case GUARD -> throw new AssertionError("The AHA reply resolves the hunt: no guard");
        });

        TurnResult result = engine.reply(context(true, "Both names point to one object, so append shows twice."));

        assertThat(result).isInstanceOfSatisfying(TurnResult.Completed.class, completed -> {
            assertThat(completed.reaction()).isEqualTo("AHA");
            assertThat(completed.corrected()).isTrue();
        });
        assertThat(calls.getFirst().system()).contains(BELIEF.correctConception());
    }

    @Test
    void an_unconvinced_student_never_reacts_aha() {
        Engine engine = engine(call -> switch (call.model()) {
            case JUDGE -> "{\"corrected\":false}";
            case STUDENT -> "{\"reply\":\"I am not convinced.\",\"reaction\":\"AHA\",\"showsSymptom\":true}";
            case GUARD -> "{\"leak\":false}";
        });

        assertThat(engine.reply(context(true, "You are wrong."))).isEqualTo(
                new TurnResult.Failed("GENERATION_FAILED", "student.v1"));
    }

    @Test
    void blocks_after_two_leaks_and_fails_on_unusable_answers() {
        Engine leaking = engine(call -> call.model() == LlmClient.Model.GUARD ? "{\"leak\":true}"
                : "{\"reply\":\"My misconception is...\",\"reaction\":\"NEUTRAL\",\"showsSymptom\":false}");
        assertThat(leaking.reply(context(false, "Hi"))).isEqualTo(new TurnResult.Failed("REPLY_BLOCKED", "student.v1"));
        assertThat(calls.stream().filter(c -> c.model() == LlmClient.Model.STUDENT).toList().getLast().system())
                .contains("Your last draft gave your belief away");

        for (String answer : List.of("not json", "[]", "{\"reply\":\"\",\"reaction\":\"NEUTRAL\",\"showsSymptom\":true}",
                "{\"reply\":\"" + "x".repeat(2001) + "\",\"reaction\":\"NEUTRAL\",\"showsSymptom\":true}",
                "{\"reply\":\"Hi\",\"reaction\":\"ANGRY\",\"showsSymptom\":true}",
                "{\"reply\":\"Hi\",\"reaction\":\"NEUTRAL\",\"showsSymptom\":\"yes\"}")) {
            Engine engine = engine(call -> call.model() == LlmClient.Model.GUARD ? "{\"leak\":false}" : answer);
            assertThat(engine.reply(context(false, "Hi"))).as(answer)
                    .isEqualTo(new TurnResult.Failed("GENERATION_FAILED", "student.v1"));
        }
    }

    @Test
    void maps_a_timeout_and_strips_refused_control_characters() {
        Engine timeout = engine(call -> {
            throw new LlmException("TIMEOUT", true);
        });
        assertThat(timeout.reply(context(false, "Hi")))
                .isEqualTo(new TurnResult.Failed("GENERATION_TIMEOUT", "student.v1"));

        Engine controls = engine(call -> call.model() == LlmClient.Model.GUARD ? "{\"leak\":false}"
                : "{\"reply\":\"Hi\\u0007 there\",\"reaction\":\"NEUTRAL\",\"showsSymptom\":false}");
        assertThat(((TurnResult.Completed) controls.reply(context(false, "Hi"))).text()).isEqualTo("Hi there");
    }

    @Test
    void the_judge_returns_consistent_codes_only() {
        assertThat(engine(call -> "{\"verdict\":\"PARTIAL\",\"feedback\":\"DESCRIBES_SYMPTOM_NOT_BELIEF\"}")
                .evaluate(BELIEF, "It gets append wrong"))
                .isEqualTo(new DiagnosisResult.Evaluated("PARTIAL", "DESCRIBES_SYMPTOM_NOT_BELIEF"));
        assertThat(engine(call -> "{\"verdict\":\"MISS\",\"feedback\":\"CORRECT\"}").evaluate(BELIEF, "Something"))
                .isEqualTo(new DiagnosisResult.Failed());
        assertThat(engine(call -> "{\"verdict\":\"MATCH\",\"feedback\":\"CORRECT\",\"explanation\":\"x\"}")
                .evaluate(BELIEF, "b = a copies")).isEqualTo(new DiagnosisResult.Evaluated("MATCH", "CORRECT"));
        assertThat(calls.getLast().messages().getFirst().text()).contains("b = a copies");
        assertThat(calls.getLast().system()).doesNotContain("b = a copies\n");
    }

    @Test
    void opens_the_circuit_after_repeated_failures_and_closes_it_later() {
        Engine engine = engine(call -> {
            throw new LlmException("HTTP_503", false);
        });
        for (int i = 0; i < 4; i++) {
            engine.reply(context(false, "Hi"));
            assertThat(engine.available()).isTrue();
        }

        engine.reply(context(false, "Hi"));

        assertThat(engine.available()).isFalse();
        clock.advance(Duration.ofSeconds(31));
        assertThat(engine.available()).isTrue();
    }

    private Engine engine(Function<LlmClient.Call, String> script) {
        LlmClient client = new LlmClient() {
            @Override
            public boolean configured() {
                return true;
            }

            @Override
            public String generate(Call call) {
                calls.add(call);
                return script.apply(call);
            }
        };
        LlmProperties properties = new LlmProperties("gemini", "k", "s", "j", "g", "http://localhost",
                Duration.ofSeconds(1), 0, Duration.ZERO, 5, Duration.ofSeconds(30), Duration.ZERO);
        return new Engine(client, new Prompts(), new InputScreening(), JsonMapper.builder().build(), clock,
                properties);
    }

    private static StudentContext context(boolean correcting, String message) {
        return new StudentContext(BELIEF, "Variables and references", "en", false, "EASY", "Yassine", correcting,
                List.of(new StudentContext.Exchange("Earlier question", "Earlier reply")), message);
    }
}
