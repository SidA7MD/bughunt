package app.bughunt.reporting;

import static org.assertj.core.api.Assertions.assertThat;

import app.bughunt.support.Api;
import app.bughunt.support.ContractSchemas;
import app.bughunt.support.Hunting;
import app.bughunt.support.IntegrationTest;
import app.bughunt.support.ScriptedLlm;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import tools.jackson.databind.JsonNode;

/**
 * Phase 4 exit criterion: after scripted hunts the report shows the three results correctly
 * (docs/modules/reports-and-classes.md section 2).
 */
@IntegrationTest
class ReportApiTest {

    private static final String PROGRAMMING = "0194b1c2-1b21-7d4f-9a02-b2c3d4e5f601";
    private static final String STATISTICS = "0194b1c2-1b22-7d4f-9a02-b2c3d4e5f602";
    /** Statistics, Probability: published at MEDIUM (seed V4). */
    private static final String PROBABILITY = "0194b1c2-2c35-7e50-8b03-c3d4e5f60705";
    /** Physics, Forces and motion: published at EASY (seed V4). */
    private static final String FORCES = "0194b1c2-2c39-7e50-8b03-c3d4e5f60709";

    @Autowired
    private MockMvc mvc;

    @Autowired
    private ScriptedLlm llm;

    @Autowired
    private JdbcClient jdbc;

    private Hunting learner;

    @BeforeEach
    void setUp() throws Exception {
        llm.reset();
        learner = new Hunting(mvc, new Api(mvc).signIn().accessToken());
    }

    @Test
    void an_empty_report_lists_nothing() throws Exception {
        MvcResult result = learner.read("/v1/me/report");

        assertThat(result.getResponse().getStatus()).isEqualTo(200);
        String body = result.getResponse().getContentAsString();
        ContractSchemas.assertMatches("LearnerReport", body);
        JsonNode report = Api.json(body);
        assertThat(report.get("totals").get("hunts").asInt()).isZero();
        assertThat(report.get("misconceptions")).isEmpty();
        assertThat(report.get("recommendedTopicIds")).isEmpty();
    }

    @Test
    void shows_the_three_results_after_scripted_hunts() throws Exception {
        String mastered = solve(Hunting.VARIABLES, "EASY");
        String detected = spotWithoutFixing(PROBABILITY, "MEDIUM");
        String blind = abandon(FORCES, "EASY");
        // An unresolved hunt adds nothing: its misconception is still hidden.
        String open = learner.createHunt(Hunting.huntBody("0194b1c2-2c33-7e50-8b03-c3d4e5f60703", "en", "HARD"))
                .getResponse().getContentAsString();

        MvcResult result = learner.read("/v1/me/report");

        assertThat(result.getResponse().getHeader("Cache-Control")).isEqualTo("private, no-cache");
        String body = result.getResponse().getContentAsString();
        ContractSchemas.assertMatches("LearnerReport", body);
        JsonNode report = Api.json(body);
        JsonNode totals = report.get("totals");
        assertThat(totals.get("hunts").asInt()).isEqualTo(3);
        assertThat(totals.get("mastered").asInt()).isEqualTo(1);
        assertThat(totals.get("detectedNotCorrected").asInt()).isEqualTo(1);
        assertThat(totals.get("blindSpots").asInt()).isEqualTo(1);
        JsonNode items = report.get("misconceptions");
        assertThat(items).hasSize(3);
        assertThat(resultOf(items, misconceptionOf(mastered))).isEqualTo("MASTERED");
        assertThat(resultOf(items, misconceptionOf(detected))).isEqualTo("DETECTED_NOT_CORRECTED");
        assertThat(resultOf(items, misconceptionOf(blind))).isEqualTo("BLIND_SPOT");
        JsonNode variables = item(items, misconceptionOf(mastered));
        assertThat(variables.get("title").asString()).isEqualTo(Hunting.VARIABLES_EN_TITLE);
        assertThat(variables.get("topic").get("id").asString()).isEqualTo(Hunting.VARIABLES);
        assertThat(variables.get("timesPlayed").asInt()).isEqualTo(1);
        // Blind spots first, then detected-not-corrected; nothing for a mastered topic.
        assertThat(strings(report.get("recommendedTopicIds"))).containsExactly(FORCES, PROBABILITY);
        String openMisconception = misconceptionOf(Api.json(open).get("id").asString());
        assertThat(body).doesNotContain(openMisconception).doesNotContain(titleOf(openMisconception));

        JsonNode statistics = Api.json(learner.read("/v1/me/report?subjectId=" + STATISTICS).getResponse()
                .getContentAsString());
        assertThat(statistics.get("misconceptions")).hasSize(1);
        assertThat(statistics.get("totals").get("hunts").asInt()).isEqualTo(1);
        assertThat(statistics.get("totals").get("detectedNotCorrected").asInt()).isEqualTo(1);
        assertThat(strings(statistics.get("recommendedTopicIds"))).containsExactly(PROBABILITY);
        JsonNode programming = Api.json(learner.read("/v1/me/report?subjectId=" + PROGRAMMING).getResponse()
                .getContentAsString());
        assertThat(programming.get("totals").get("mastered").asInt()).isEqualTo(1);
        assertThat(programming.get("recommendedTopicIds")).isEmpty();
    }

    @Test
    void keeps_the_best_result_and_counts_every_play() throws Exception {
        String first = abandon(Hunting.VARIABLES, "EASY");
        String second = solve(Hunting.VARIABLES, "EASY");
        String third = abandon(Hunting.VARIABLES, "EASY");
        assertThat(misconceptionOf(second)).isEqualTo(misconceptionOf(first)).isEqualTo(misconceptionOf(third));

        JsonNode report = Api.json(learner.read("/v1/me/report").getResponse().getContentAsString());

        assertThat(report.get("misconceptions")).hasSize(1);
        JsonNode item = report.get("misconceptions").get(0);
        assertThat(item.get("result").asString()).isEqualTo("MASTERED");
        assertThat(item.get("timesPlayed").asInt()).isEqualTo(3);
        assertThat(report.get("totals").get("hunts").asInt()).isEqualTo(3);
        assertThat(report.get("totals").get("mastered").asInt()).isEqualTo(1);
        assertThat(report.get("totals").get("blindSpots").asInt()).isZero();
    }

    @Test
    void answers_not_modified_until_a_hunt_resolves() throws Exception {
        abandon(Hunting.VARIABLES, "EASY");
        MvcResult first = learner.read("/v1/me/report");
        String etag = first.getResponse().getHeader("ETag");
        assertThat(etag).matches("^\"[0-9]+\"$");

        MvcResult same = learner.readIfNoneMatch("/v1/me/report", etag);
        assertThat(same.getResponse().getStatus()).isEqualTo(304);
        assertThat(same.getResponse().getContentAsString()).isEmpty();

        abandon(FORCES, "EASY");
        MvcResult changed = learner.readIfNoneMatch("/v1/me/report", etag);
        assertThat(changed.getResponse().getStatus()).isEqualTo(200);
        assertThat(changed.getResponse().getHeader("ETag")).isNotEqualTo(etag);
    }

    @Test
    void refuses_a_malformed_subject() throws Exception {
        Hunting.assertCode(learner.read("/v1/me/report?subjectId=maths"), 400, "VALIDATION_FAILED");
    }

    private String solve(String topic, String difficulty) throws Exception {
        String id = start(topic, difficulty);
        llm.verdict("MATCH", "CORRECT");
        learner.playDiagnosis(id, "The student holds the hidden belief here");
        llm.corrected(true);
        llm.student(call -> ScriptedLlm.studentJson("Oh! Now I see it.", "AHA", false));
        learner.playTurn(id, "Here is the right idea, explained step by step.");
        llm.reset();
        assertThat(learner.hunt(id).get("outcome").asString()).isEqualTo("SPOTTED_AND_FIXED");
        return id;
    }

    /** Named, then the turn budget runs out in CORRECTING (docs/modules/hunts.md section 2). */
    private String spotWithoutFixing(String topic, String difficulty) throws Exception {
        setSetting("S-01", 5);
        String id;
        try {
            id = start(topic, difficulty);
        } finally {
            setSetting("S-01", 20);
        }
        llm.verdict("MATCH", "CORRECT");
        learner.playDiagnosis(id, "The student holds the hidden belief here");
        llm.reset();
        for (int i = 0; i < 5; i++) {
            learner.playTurn(id, "Think about it again, step " + i);
        }
        assertThat(learner.hunt(id).get("outcome").asString()).isEqualTo("SPOTTED_NOT_FIXED");
        return id;
    }

    private void setSetting(String key, int value) {
        jdbc.sql("UPDATE admin.settings SET value = :value WHERE key = :key").param("value", value).param("key", key)
                .update();
    }

    private String abandon(String topic, String difficulty) throws Exception {
        String id = start(topic, difficulty);
        learner.abandon(id, learner.hunt(id).get("version").asLong());
        assertThat(learner.hunt(id).get("outcome").asString()).isEqualTo("ABANDONED");
        return id;
    }

    private String start(String topic, String difficulty) throws Exception {
        MvcResult created = learner.createHunt(Hunting.huntBody(topic, "en", difficulty));
        assertThat(created.getResponse().getStatus()).isEqualTo(201);
        return Api.json(created.getResponse().getContentAsString()).get("id").asString();
    }

    private String misconceptionOf(String huntId) {
        return jdbc.sql("SELECT misconception_id::text FROM game.hunts WHERE id = :id::uuid").param("id", huntId)
                .query(String.class).single();
    }

    private String titleOf(String misconceptionId) {
        return jdbc.sql("SELECT title FROM catalog.misconceptions WHERE id = :id::uuid").param("id", misconceptionId)
                .query(String.class).single();
    }

    private static JsonNode item(JsonNode items, String misconceptionId) {
        for (JsonNode item : items) {
            if (item.get("misconceptionId").asString().equals(misconceptionId)) {
                return item;
            }
        }
        throw new AssertionError("Not in the report: " + misconceptionId);
    }

    private static String resultOf(JsonNode items, String misconceptionId) {
        return item(items, misconceptionId).get("result").asString();
    }

    private static List<String> strings(JsonNode array) {
        List<String> out = new ArrayList<>();
        array.forEach(item -> out.add(item.asString()));
        return out;
    }
}
