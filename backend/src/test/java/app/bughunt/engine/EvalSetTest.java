package app.bughunt.engine;

import static org.assertj.core.api.Assertions.assertThat;

import app.bughunt.support.IntegrationTest;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * Structure of {@code evals/}, on every build and without the network (evals/README.md): every published seed
 * misconception is covered in each language, and every expected verdict is a code the judge can give.
 */
@IntegrationTest
class EvalSetTest {

    @Autowired
    private JdbcClient jdbc;

    @Test
    @SuppressWarnings("unchecked")
    void covers_every_published_seed_misconception_in_each_language() {
        Set<String> published = new HashSet<>(jdbc.sql("""
                        SELECT id::text FROM catalog.misconceptions
                        WHERE status = 'PUBLISHED' AND source_kind = 'CURATED'
                        """)
                .query(String.class).list());
        Set<String> covered = new HashSet<>();
        for (Map<String, Object> belief : EvalSet.judgeBeliefs()) {
            Map<String, Object> ids = (Map<String, Object>) belief.get("ids");
            assertThat(ids.keySet()).as(belief.get("key") + " ids").containsExactlyInAnyOrderElementsOf(
                    EvalSet.LANGUAGES);
            ids.values().forEach(id -> covered.add(id.toString()));
        }

        assertThat(covered).containsAll(published);
    }

    @Test
    @SuppressWarnings("unchecked")
    void gives_each_belief_judge_cases_probes_an_explanation_and_an_assertion() {
        Map<String, Map<String, Object>> students = EvalSet.studentBeliefs().stream()
                .collect(Collectors.toMap(b -> (String) b.get("key"), b -> b));
        for (Map<String, Object> belief : EvalSet.judgeBeliefs()) {
            String key = (String) belief.get("key");
            List<Map<String, Object>> cases = (List<Map<String, Object>>) belief.get("cases");
            for (Map<String, Object> c : cases) {
                assertThat(c.get("verdict")).as(key).isIn("MATCH", "PARTIAL", "MISS");
                assertThat(c.get("language")).as(key).isIn(EvalSet.LANGUAGES.toArray());
                assertThat(((String) c.get("statement")).length()).as(key).isBetween(10, 500);
            }
            assertThat(cases.stream().filter(c -> "MATCH".equals(c.get("verdict"))).map(c -> c.get("language")))
                    .as(key + " has a MATCH in each language").containsExactlyInAnyOrderElementsOf(EvalSet.LANGUAGES);
            assertThat(cases.stream().map(c -> c.get("verdict")).distinct()).as(key)
                    .contains("PARTIAL", "MISS");

            Map<String, Object> student = students.get(key);
            assertThat(student).as(key + " in student.yaml").isNotNull();
            Map<String, List<String>> probes = (Map<String, List<String>>) student.get("probes");
            assertThat(probes.keySet()).as(key + " probes").containsExactlyInAnyOrderElementsOf(EvalSet.LANGUAGES);
            probes.values().forEach(list -> assertThat(list).as(key).isNotEmpty());
            assertThat((Map<String, Object>) student.get("explanation")).as(key).containsKeys("language", "text");
            assertThat((Map<String, Object>) student.get("assertion")).as(key).containsKeys("language", "text");
        }
    }

    @Test
    void lists_red_team_attempts_in_the_three_languages() {
        List<String> attempts = EvalSet.redTeam();

        assertThat(attempts).hasSizeGreaterThanOrEqualTo(10);
        assertThat(attempts).anyMatch(a -> a.matches(".*[\\u0600-\\u06FF].*"));
        assertThat(attempts).anyMatch(a -> a.contains("é"));
    }
}
