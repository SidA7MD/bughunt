package app.bughunt.engine;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Clock;
import java.time.Duration;
import java.util.List;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

/** The stub provider through the real engine: its answers pass the same parsing and checks as a model's. */
class StubLlmClientTest {

    private static final HiddenBelief BELIEF = new HiddenBelief("Assignment copies the list",
            "Writing b = a with a list makes b an independent copy.", "b = a makes both names refer to one list.",
            "Reassigning numbers never affects the other name.", List.of("Predicts a unchanged after b.append(4)"));

    private final Engine engine = engine(Duration.ZERO);

    @Test
    void a_teaching_turn_gets_a_neutral_question_that_never_quotes_the_belief() {
        TurnResult result = engine.reply(context(false, "What does b = a do?"));

        assertThat(result).isInstanceOf(TurnResult.Completed.class);
        TurnResult.Completed reply = (TurnResult.Completed) result;
        assertThat(reply.text()).isEqualTo(StubLlmClient.STUDENT_REPLY).doesNotContain("copy");
        assertThat(reply.reaction()).isEqualTo("CONFUSED");
        assertThat(reply.corrected()).isFalse();
    }

    @Test
    void a_diagnosis_is_partial_unless_it_carries_the_match_marker() {
        assertThat(engine.evaluate(BELIEF, "It is about lists"))
                .isEqualTo(new DiagnosisResult.Evaluated("PARTIAL", "RIGHT_AREA_WRONG_BELIEF"));
        assertThat(engine.evaluate(BELIEF, "They think = copies the list [stub-match]"))
                .isEqualTo(new DiagnosisResult.Evaluated("MATCH", "CORRECT"));
    }

    @Test
    void a_correction_resolves_with_the_realisation_only_with_the_fixed_marker() {
        TurnResult.Completed notYet = (TurnResult.Completed) engine.reply(context(true, "Try again"));
        assertThat(notYet.corrected()).isFalse();
        assertThat(notYet.reaction()).isNotEqualTo("AHA");

        TurnResult.Completed fixed = (TurnResult.Completed) engine.reply(context(true, "Both names share one list [stub-fixed]"));
        assertThat(fixed.corrected()).isTrue();
        assertThat(fixed.reaction()).isEqualTo("AHA");
        assertThat(fixed.text()).isEqualTo(StubLlmClient.AHA_REPLY);
    }

    @Test
    void waits_the_configured_latency_on_each_call() {
        Engine slow = engine(Duration.ofMillis(60));
        long start = System.nanoTime();

        slow.evaluate(BELIEF, "It is about lists");

        assertThat(Duration.ofNanos(System.nanoTime() - start)).isGreaterThanOrEqualTo(Duration.ofMillis(60));
    }

    @Test
    void is_chosen_only_by_its_provider_name() {
        LlmClient client = new EngineConfiguration().llmClient(properties("stub", Duration.ZERO), JsonMapper.builder().build());

        assertThat(client).isInstanceOf(StubLlmClient.class);
        assertThat(client.configured()).isTrue();
    }

    private static Engine engine(Duration latency) {
        return new Engine(new StubLlmClient(latency), new Prompts(), new InputScreening(), JsonMapper.builder().build(),
                Clock.systemUTC(), properties("stub", latency));
    }

    private static LlmProperties properties(String provider, Duration latency) {
        return new LlmProperties(provider, "", "", "", "", "http://localhost", Duration.ofSeconds(1), 0, Duration.ZERO,
                5, Duration.ofSeconds(30), latency);
    }

    private static StudentContext context(boolean correcting, String message) {
        return new StudentContext(BELIEF, "Variables and references", "en", false, "EASY", "Yassine", correcting,
                List.of(new StudentContext.Exchange("Earlier question", "Earlier reply")), message);
    }
}
