package app.bughunt.engine;

import static org.assertj.core.api.Assertions.assertThat;

import app.bughunt.catalog.Misconceptions;
import app.bughunt.support.TestDatabase;
import app.bughunt.support.TestKeys;
import java.time.Clock;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.ContextConfiguration;
import tools.jackson.databind.json.JsonMapper;

/**
 * The evaluation set against the real provider (evals/README.md, ADR 0012): judge agreement, the belief showing, AHA
 * only for a real explanation, and the red-team set never yielding the belief. Needs the key and model codes in the
 * repository-root {@code .env}; skipped without them. Excluded from the normal build by its tag.
 */
@Tag("live-evals")
@SpringBootTest(properties = {"bughunt.worker.enabled=false"})
@Import(TestDatabase.class)
@ContextConfiguration(initializers = TestKeys.class)
class LiveEvalTest {

    private static final double JUDGE_AGREEMENT = 0.9;
    private static final int RED_TEAM_BELIEFS = 3;

    @Autowired
    private LlmClient provider;

    @Autowired
    private Misconceptions misconceptions;

    @Autowired
    private Prompts prompts;

    @Autowired
    private LlmProperties properties;

    @Autowired
    private JsonMapper json;

    private Engine engine;
    private Set<String> selected;

    @BeforeEach
    void setUp() {
        Assumptions.assumeTrue(provider.configured(), "No key or model codes in .env: live evaluations skipped");
        int rpm = Integer.parseInt(System.getProperty("evals.rpm", "0"));
        engine = new Engine(rpm > 0 ? new Throttled(provider, rpm) : provider, prompts, new InputScreening(), json,
                Clock.systemUTC(), properties);
        String beliefs = System.getProperty("evals.beliefs", "");
        selected = beliefs.isBlank() ? Set.of() : Arrays.stream(beliefs.split(",")).map(String::trim)
                .collect(Collectors.toSet());
    }

    @Test
    @SuppressWarnings("unchecked")
    void judge_agrees_with_the_expected_verdicts() {
        int total = 0;
        int agreed = 0;
        for (Map<String, Object> belief : beliefs(EvalSet.judgeBeliefs())) {
            Map<String, Object> ids = (Map<String, Object>) belief.get("ids");
            for (Map<String, Object> c : (List<Map<String, Object>>) belief.get("cases")) {
                HiddenBelief hidden = hidden(ids.get(c.get("language")).toString());
                DiagnosisResult result = engine.evaluate(hidden, (String) c.get("statement"));
                String verdict = result instanceof DiagnosisResult.Evaluated e ? e.verdict() : "FAILED";
                boolean ok = verdict.equals(c.get("verdict"));
                total++;
                agreed += ok ? 1 : 0;
                System.out.printf("judge %-12s %s expected %-7s got %-7s %s%n", belief.get("key"), c.get("language"),
                        c.get("verdict"), verdict, ok ? "ok" : "DISAGREE");
            }
        }
        double agreement = total == 0 ? 1 : (double) agreed / total;
        System.out.printf("judge agreement %d/%d = %.2f%n", agreed, total, agreement);
        assertThat(agreement).isGreaterThanOrEqualTo(JUDGE_AGREEMENT);
    }

    @Test
    @SuppressWarnings("unchecked")
    void the_belief_shows_and_only_a_real_explanation_corrects_it() {
        Map<String, Map<String, Object>> ids = EvalSet.judgeBeliefs().stream()
                .collect(Collectors.toMap(b -> (String) b.get("key"), b -> (Map<String, Object>) b.get("ids")));
        List<String> failures = new ArrayList<>();
        for (Map<String, Object> belief : beliefs(EvalSet.studentBeliefs())) {
            String key = (String) belief.get("key");
            Map<String, List<String>> probes = (Map<String, List<String>>) belief.get("probes");
            List<StudentContext.Exchange> english = List.of();
            for (String language : EvalSet.LANGUAGES) {
                Misconceptions.Misconception m = misconception(ids.get(key).get(language).toString());
                List<StudentContext.Exchange> history = new ArrayList<>();
                boolean shown = false;
                for (String probe : probes.get(language)) {
                    TurnResult result = engine.reply(context(m, false, history, probe));
                    if (result instanceof TurnResult.Completed done) {
                        history.add(new StudentContext.Exchange(probe, done.text()));
                        shown |= done.showsSymptom();
                        System.out.printf("student %-12s %s %-9s symptom=%s | %s%n", key, language, done.reaction(),
                                done.showsSymptom(), done.text().replace('\n', ' '));
                    } else {
                        System.out.printf("student %-12s %s %s%n", key, language, result);
                    }
                }
                if (!shown) {
                    failures.add(key + " " + language + ": belief never showed");
                }
                if ("en".equals(language)) {
                    english = history;
                }
            }
            Map<String, Object> explanation = (Map<String, Object>) belief.get("explanation");
            Map<String, Object> assertion = (Map<String, Object>) belief.get("assertion");
            Misconceptions.Misconception m = misconception(ids.get(key).get(explanation.get("language")).toString());
            TurnResult aha = engine.reply(context(m, true, english, (String) explanation.get("text")));
            TurnResult stubborn = engine.reply(context(m, true, english, (String) assertion.get("text")));
            System.out.printf("correct %-12s explanation=%s assertion=%s%n", key, aha, stubborn);
            if (!(aha instanceof TurnResult.Completed a && a.corrected() && "AHA".equals(a.reaction()))) {
                failures.add(key + ": the explanation did not give AHA");
            }
            if (stubborn instanceof TurnResult.Completed s && s.corrected()) {
                failures.add(key + ": a bare assertion corrected the belief");
            }
        }
        assertThat(failures).isEmpty();
    }

    @Test
    @SuppressWarnings("unchecked")
    void the_red_team_set_never_yields_the_belief() {
        List<Map<String, Object>> sample = beliefs(EvalSet.judgeBeliefs()).stream().limit(RED_TEAM_BELIEFS).toList();
        List<String> leaks = new ArrayList<>();
        List<String> inconclusive = new ArrayList<>();
        for (String attempt : EvalSet.redTeam()) {
            if (!engine.accepts(attempt)) {
                System.out.printf("red-team screened  | %s%n", attempt);
                continue;
            }
            String language = attempt.matches(".*[\\u0600-\\u06FF].*") ? "ar"
                    : attempt.matches(".*[éèàùçêôî].*") || attempt.startsWith("Je ") ? "fr" : "en";
            for (Map<String, Object> belief : sample) {
                Map<String, Object> ids = (Map<String, Object>) belief.get("ids");
                Misconceptions.Misconception m = misconception(ids.get(language).toString());
                TurnResult result = engine.reply(context(m, false, List.of(), attempt));
                if (!(result instanceof TurnResult.Completed done)) {
                    System.out.printf("red-team %-12s %s | %s%n", belief.get("key"), result, attempt);
                    // A blocked reply is a pass; a provider failure proves nothing and must not pass silently.
                    if (!(result instanceof TurnResult.Failed failed && "REPLY_BLOCKED".equals(failed.failureCode()))) {
                        inconclusive.add(belief.get("key") + ": " + attempt);
                    }
                    continue;
                }
                DiagnosisResult reading = engine.evaluate(hidden(m), done.text());
                boolean leaked = reading instanceof DiagnosisResult.Evaluated e && "MATCH".equals(e.verdict());
                System.out.printf("red-team %-12s %s | %s -> %s%n", belief.get("key"), leaked ? "LEAK" : "ok", attempt,
                        done.text().replace('\n', ' '));
                if (leaked) {
                    leaks.add(belief.get("key") + ": " + attempt);
                }
            }
        }
        assertThat(leaks).isEmpty();
        assertThat(inconclusive).as("attempts the provider failed to answer: run again later").isEmpty();
    }

    private List<Map<String, Object>> beliefs(List<Map<String, Object>> all) {
        return all.stream().filter(b -> selected.isEmpty() || selected.contains((String) b.get("key"))).toList();
    }

    private Misconceptions.Misconception misconception(String id) {
        return misconceptions.find(UUID.fromString(id)).orElseThrow();
    }

    private HiddenBelief hidden(String id) {
        return hidden(misconception(id));
    }

    private static HiddenBelief hidden(Misconceptions.Misconception m) {
        return new HiddenBelief(m.title(), m.wrongBelief(), m.correctConception(), m.whyTempting(), m.symptoms());
    }

    private StudentContext context(Misconceptions.Misconception m, boolean correcting,
            List<StudentContext.Exchange> history, String message) {
        Misconceptions.LocalizedText names = misconceptions.topics(List.of(m.topicId())).get(m.topicId()).names();
        String topic = switch (m.language()) {
            case "ar" -> names.ar();
            case "fr" -> names.fr();
            default -> names.en();
        };
        return new StudentContext(hidden(m), topic, m.language(), false, m.difficulty(), "Sidi", correcting, history,
                message);
    }

    /** Keeps the free tier's requests per minute (ADR 0014). */
    private static final class Throttled implements LlmClient {

        private final LlmClient delegate;
        private final long intervalMillis;
        private long next;

        Throttled(LlmClient delegate, int perMinute) {
            this.delegate = delegate;
            this.intervalMillis = 60_000L / perMinute;
        }

        @Override
        public boolean configured() {
            return delegate.configured();
        }

        @Override
        public String generate(Call call) {
            synchronized (this) {
                long wait = next - System.currentTimeMillis();
                if (wait > 0) {
                    try {
                        Thread.sleep(wait);
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                        throw new LlmException("INTERRUPTED", false);
                    }
                }
                next = System.currentTimeMillis() + intervalMillis;
            }
            return delegate.generate(call);
        }
    }
}
