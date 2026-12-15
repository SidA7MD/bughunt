package app.bughunt.game;

import static org.assertj.core.api.Assertions.assertThat;

import app.bughunt.support.Api;
import app.bughunt.support.ContractSchemas;
import app.bughunt.support.Hunting;
import app.bughunt.support.IntegrationTest;
import app.bughunt.support.ScriptedLlm;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import tools.jackson.databind.JsonNode;

/** Hunts module, phase 4: createHint, getHuntDebrief and flagTurn (docs/modules/hunts.md), through the real API. */
@IntegrationTest
class HintDebriefFlagApiTest {

    /** The two authored hints of the English Variables misconception (seed V4). */
    private static final String HINT_1 = "Try printing the first list after changing the second name. What do you see?";
    private static final String HINT_2 = "Think about whether b = a creates a new list or a new name for an existing list.";

    @Autowired
    private MockMvc mvc;

    @Autowired
    private ScriptedLlm llm;

    @Autowired
    private JdbcClient jdbc;

    private Api api;
    private Hunting learner;

    @BeforeEach
    void setUp() throws Exception {
        llm.reset();
        api = new Api(mvc);
        learner = new Hunting(mvc, api.signIn().accessToken());
    }

    @Test
    void reveals_the_authored_hints_in_order_at_the_penalty_fixed_at_creation() throws Exception {
        JsonNode created = learner.newHunt();
        String id = created.get("id").asString();
        assertThat(strings(created.get("allowedActions")))
                .containsExactly("SEND_TURN", "SUBMIT_DIAGNOSIS", "REQUEST_HINT", "ABANDON");
        assertThat(created.get("hintPenalty").asInt()).isEqualTo(10);
        setSetting("S-06", 25);
        try {
            MvcResult first = learner.hint(id, created.get("version").asLong());

            assertThat(first.getResponse().getStatus()).isEqualTo(201);
            assertThat(first.getResponse().getHeader("Location")).isNull();
            assertThat(first.getResponse().getHeader("Cache-Control")).isEqualTo("no-store");
            String body = first.getResponse().getContentAsString();
            ContractSchemas.assertMatches("Hint", body);
            JsonNode hint = Api.json(body);
            assertThat(hint.get("level").asInt()).isEqualTo(1);
            assertThat(hint.get("text").asString()).isEqualTo(HINT_1);
            assertThat(hint.get("language").asString()).isEqualTo("en");
            assertThat(hint.get("pointsCost").asInt()).isEqualTo(10);
        } finally {
            setSetting("S-06", 10);
        }

        String huntBody = learner.read("/v1/hunts/" + id).getResponse().getContentAsString();
        ContractSchemas.assertMatches("Hunt", huntBody);
        JsonNode hunt = Api.json(huntBody);
        assertThat(hunt.get("version").asLong()).isEqualTo(created.get("version").asLong() + 1);
        assertThat(hunt.get("hintPenalty").asInt()).isEqualTo(10);
        assertThat(Instant.parse(hunt.get("expiresAt").asString()))
                .isAfterOrEqualTo(Instant.parse(created.get("expiresAt").asString()));
        assertThat(hunt.get("hints")).hasSize(1);
        assertThat(hunt.get("hints").get(0).get("text").asString()).isEqualTo(HINT_1);

        JsonNode second = Api.json(learner.hint(id, hunt.get("version").asLong()).getResponse().getContentAsString());
        assertThat(second.get("level").asInt()).isEqualTo(2);
        assertThat(second.get("text").asString()).isEqualTo(HINT_2);

        // S-03 is 3, but only two hints were authored: the button goes and a third request is refused.
        JsonNode spent = learner.hunt(id);
        assertThat(spent.get("hintLimit").asInt()).isEqualTo(3);
        assertThat(spent.get("hints")).hasSize(2);
        assertThat(strings(spent.get("allowedActions"))).doesNotContain("REQUEST_HINT");
        assertCode(learner.hint(id, spent.get("version").asLong()), 409, "HINT_LIMIT_REACHED");
    }

    @Test
    void a_hint_never_breaks_the_rules_of_the_hunt() throws Exception {
        JsonNode created = learner.newHunt();
        String id = created.get("id").asString();
        long version = created.get("version").asLong();

        assertCode(learner.hint(id, version + 3), 409, "HUNT_VERSION_MISMATCH");
        Hunting stranger = new Hunting(mvc, api.signIn().accessToken());
        assertCode(stranger.hint(id, version), 404, "NOT_FOUND");
        assertCode(learner.send(id, "/hints", "{}", UUID.randomUUID()), 400, "VALIDATION_FAILED");

        // A pending turn leaves the hint open (docs/modules/hunts.md section 3).
        llm.hold();
        try {
            MvcResult accepted = learner.turn(id, version, "What does b hold now?");
            assertThat(accepted.getResponse().getStatus()).isEqualTo(202);
            JsonNode busy = learner.hunt(id);
            assertThat(strings(busy.get("allowedActions"))).containsExactly("REQUEST_HINT", "ABANDON");
            assertThat(learner.hint(id, busy.get("version").asLong()).getResponse().getStatus()).isEqualTo(201);
            llm.open();
            learner.awaitDone(accepted.getResponse().getHeader("Location"));
        } finally {
            llm.open();
        }

        JsonNode abandoned = Api.json(learner.abandon(id, learner.hunt(id).get("version").asLong()).getResponse()
                .getContentAsString());
        assertCode(learner.hint(id, abandoned.get("version").asLong()), 409, "HUNT_NOT_ACTIVE");
    }

    /** Giving up after naming the belief keeps the credit for spotting it (docs/modules/hunts.md section 2). */
    @Test
    void the_score_deducts_the_hints_taken_and_giving_up_in_correction_keeps_the_spotting() throws Exception {
        String id = learner.newHunt().get("id").asString();
        learner.hint(id, learner.hunt(id).get("version").asLong());
        learner.hint(id, learner.hunt(id).get("version").asLong());
        llm.verdict("MATCH", "CORRECT");
        learner.playDiagnosis(id, "The student believes b = a copies the list");

        JsonNode abandoned = Api.json(learner.abandon(id, learner.hunt(id).get("version").asLong()).getResponse()
                .getContentAsString());

        assertThat(abandoned.get("status").asString()).isEqualTo("REVEALED");
        assertThat(abandoned.get("outcome").asString()).isEqualTo("SPOTTED_NOT_FIXED");
        assertThat(jdbc.sql("""
                        SELECT r.best_result FROM reporting.learner_misconception_results r
                        JOIN game.hunts h ON h.learner_id = r.learner_id AND h.misconception_id = r.misconception_id
                        WHERE h.id = :id::uuid
                        """).param("id", id).query(String.class).single()).isEqualTo("DETECTED_NOT_CORRECTED");
        JsonNode score = abandoned.get("score");
        assertThat(score.get("findPoints").asInt()).isEqualTo(100);
        assertThat(score.get("hintPenalty").asInt()).isEqualTo(20);
        assertThat(score.get("points").asInt()).isEqualTo(80);
    }

    @Test
    void the_debrief_exists_only_after_resolution() throws Exception {
        String id = learner.newHunt().get("id").asString();
        learner.playTurn(id, "If b = a and I append 4 to b, what is a?");
        llm.verdict("MATCH", "CORRECT");
        learner.playDiagnosis(id, "The student believes b = a copies the list");

        MvcResult early = learner.read("/v1/hunts/" + id + "/debrief");
        assertCode(early, 409, "HUNT_NOT_RESOLVED");
        assertThat(early.getResponse().getContentAsString()).doesNotContain(Hunting.VARIABLES_EN_TITLE);
    }

    @Test
    void the_debrief_reveals_the_misconception_its_symptoms_the_diagnoses_and_the_score() throws Exception {
        String id = learner.newHunt().get("id").asString();
        llm.student(call -> ScriptedLlm.studentJson("Then a stays [1, 2, 3], obviously.", "CONFIDENT", true));
        learner.playTurn(id, "If b = a and I append 4 to b, what is a?");
        llm.student(call -> ScriptedLlm.studentJson("What do you mean by that?", "CONFUSED", false));
        learner.playTurn(id, "Let us talk about something else");
        llm.verdict("PARTIAL", "RIGHT_AREA_WRONG_BELIEF");
        learner.playDiagnosis(id, "The student thinks append makes a new list");
        llm.diagnosisJudge(call -> "not json");
        learner.playDiagnosis(id, "The student believes something about lists");
        llm.verdict("MATCH", "CORRECT");
        learner.playDiagnosis(id, "The student believes b = a copies the list");
        learner.hint(id, learner.hunt(id).get("version").asLong());
        llm.corrected(true);
        llm.student(call -> ScriptedLlm.studentJson("Oh! Both names point to the same list.", "AHA", false));
        learner.playTurn(id, "b = a gives a second name to the same list object, so append is seen through both.");

        MvcResult result = learner.read("/v1/hunts/" + id + "/debrief");

        assertThat(result.getResponse().getStatus()).isEqualTo(200);
        assertThat(result.getResponse().getHeader("Cache-Control")).isEqualTo("no-store");
        String body = result.getResponse().getContentAsString();
        ContractSchemas.assertMatches("HuntDebrief", body);
        JsonNode debrief = Api.json(body);
        assertThat(debrief.get("huntId").asString()).isEqualTo(id);
        assertThat(debrief.get("outcome").asString()).isEqualTo("SPOTTED_AND_FIXED");
        assertThat(debrief.get("misconception").get("title").asString()).isEqualTo(Hunting.VARIABLES_EN_TITLE);
        assertThat(integers(debrief.get("symptomTurnNumbers"))).containsExactly(1);
        assertThat(debrief.get("correctionTurnNumber").asInt()).isEqualTo(3);
        JsonNode diagnoses = debrief.get("diagnoses");
        assertThat(diagnoses).hasSize(2);
        assertThat(diagnoses.get(0).get("attemptNumber").asInt()).isEqualTo(1);
        assertThat(diagnoses.get(0).get("verdict").asString()).isEqualTo("PARTIAL");
        assertThat(diagnoses.get(1).get("attemptNumber").asInt()).isEqualTo(2);
        assertThat(diagnoses.get(1).get("feedbackCode").asString()).isEqualTo("CORRECT");
        JsonNode score = debrief.get("score");
        assertThat(score.get("findPoints").asInt()).isEqualTo(80);
        assertThat(score.get("hintPenalty").asInt()).isEqualTo(10);
        assertThat(score.get("efficiencyBonus").asInt()).isEqualTo(2 * (20 - 3));
        assertThat(score.get("points").asInt()).isEqualTo(80 + 50 - 10 + 34);
        assertThat(score).isEqualTo(learner.hunt(id).get("score"));
        // Mastered: nothing to recommend yet.
        assertThat(debrief.get("recommendedTopicIds")).isEmpty();

        Hunting stranger = new Hunting(mvc, api.signIn().accessToken());
        assertCode(stranger.read("/v1/hunts/" + id + "/debrief"), 404, "NOT_FOUND");
    }

    @Test
    void the_debrief_recommends_the_topics_of_blind_spots() throws Exception {
        String id = learner.newHunt().get("id").asString();
        learner.abandon(id, learner.hunt(id).get("version").asLong());

        JsonNode debrief = Api.json(learner.read("/v1/hunts/" + id + "/debrief").getResponse().getContentAsString());

        assertThat(debrief.get("outcome").asString()).isEqualTo("ABANDONED");
        assertThat(debrief.get("correctionTurnNumber").isNull()).isTrue();
        assertThat(strings(debrief.get("recommendedTopicIds"))).containsExactly(Hunting.VARIABLES);
    }

    @Test
    void reports_a_completed_reply_once_and_signals_the_administrators() throws Exception {
        Api.Tokens admin = api.signIn();
        jdbc.sql("UPDATE identity.accounts SET roles = ARRAY['LEARNER', 'ADMIN'] WHERE id = :id")
                .param("id", admin.accountId()).update();
        String id = learner.newHunt().get("id").asString();
        String turnId = learner.playTurn(id, "What is a after b.append(4)?").get("id").asString();
        UUID key = UUID.randomUUID();
        String body = "{\"reason\":\"INCONSISTENT_BELIEF\",\"comment\":\"It said the opposite before.\"}";

        MvcResult created = learner.flag(id, turnId, body, key);

        assertThat(created.getResponse().getStatus()).isEqualTo(201);
        assertThat(created.getResponse().getHeader("Location")).isNull();
        String flagBody = created.getResponse().getContentAsString();
        ContractSchemas.assertMatches("TurnFlag", flagBody);
        JsonNode flag = Api.json(flagBody);
        assertThat(flag.get("turnId").asString()).isEqualTo(turnId);
        assertThat(flag.get("reason").asString()).isEqualTo("INCONSISTENT_BELIEF");

        MvcResult replayed = learner.flag(id, turnId, body, key);
        assertThat(replayed.getResponse().getStatus()).isEqualTo(201);
        assertThat(replayed.getResponse().getHeader("Idempotent-Replayed")).isEqualTo("true");
        assertThat(replayed.getResponse().getContentAsString()).isEqualTo(flagBody);
        assertCode(learner.flag(id, turnId, "{\"reason\":\"OTHER\"}", UUID.randomUUID()), 409,
                "TURN_ALREADY_FLAGGED");

        Hunting adminSession = new Hunting(mvc, admin.accessToken());
        String adminEvents = adminSession.read("/v1/sync?since=0").getResponse().getContentAsString();
        assertThat(adminEvents).contains("admin.turn_flagged").contains(flag.get("id").asString());
        assertThat(learner.read("/v1/sync?since=0").getResponse().getContentAsString())
                .doesNotContain("admin.turn_flagged");
        assertThat(jdbc.sql("SELECT count(*) FROM game.turn_flags WHERE turn_id = :id::uuid").param("id", turnId)
                .query(Integer.class).single()).isEqualTo(1);
    }

    @Test
    void refuses_to_report_a_reply_not_completed_or_not_owned() throws Exception {
        JsonNode created = learner.newHunt();
        String id = created.get("id").asString();
        String body = "{\"reason\":\"BROKE_CHARACTER\"}";
        llm.failEverything();
        String failedTurn = learner.playTurn(id, "Hello there").get("id").asString();
        llm.reset();
        assertCode(learner.flag(id, failedTurn, body, UUID.randomUUID()), 409, "TURN_NOT_COMPLETED");

        llm.hold();
        try {
            MvcResult accepted = learner.turn(id, learner.hunt(id).get("version").asLong(), "And now?");
            String pendingTurn = Api.json(accepted.getResponse().getContentAsString()).get("id").asString();
            assertCode(learner.flag(id, pendingTurn, body, UUID.randomUUID()), 409, "TURN_NOT_COMPLETED");
            llm.open();
            learner.awaitDone(accepted.getResponse().getHeader("Location"));
        } finally {
            llm.open();
        }

        String turnId = learner.playTurn(id, "One more question").get("id").asString();
        Hunting stranger = new Hunting(mvc, api.signIn().accessToken());
        assertCode(stranger.flag(id, turnId, body, UUID.randomUUID()), 404, "NOT_FOUND");
        assertCode(learner.flag(id, UUID.randomUUID().toString(), body, UUID.randomUUID()), 404, "NOT_FOUND");
        assertCode(learner.flag(id, turnId, "{\"reason\":\"BORING\"}", UUID.randomUUID()), 400, "VALIDATION_FAILED");
        assertCode(learner.flag(id, turnId, "{\"reason\":\"OTHER\",\"comment\":\"\"}", UUID.randomUUID()), 400,
                "VALIDATION_FAILED");
    }

    private void setSetting(String key, int value) {
        jdbc.sql("UPDATE admin.settings SET value = :value WHERE key = :key").param("value", value).param("key", key)
                .update();
    }

    private static void assertCode(MvcResult result, int status, String code) throws Exception {
        Hunting.assertCode(result, status, code);
    }

    private static List<String> strings(JsonNode array) {
        List<String> out = new ArrayList<>();
        array.forEach(item -> out.add(item.asString()));
        return out;
    }

    private static List<Integer> integers(JsonNode array) {
        List<Integer> out = new ArrayList<>();
        array.forEach(item -> out.add(item.asInt()));
        return out;
    }
}
