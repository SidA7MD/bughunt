package app.bughunt.admin;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import app.bughunt.support.Api;
import app.bughunt.support.ContractSchemas;
import app.bughunt.support.Hunting;
import app.bughunt.support.IntegrationTest;
import app.bughunt.support.ScriptedLlm;
import app.bughunt.support.TestKeys;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import tools.jackson.databind.JsonNode;

/**
 * The review queue and its decisions (docs/modules/misconceptions.md), and reported replies (docs/modules/admin.md),
 * on the administration host.
 */
@IntegrationTest
class ReviewAndFlagApiTest {

    private static final String ADMIN_HOST = "https://admin.bughunt.app";
    private static final String QUEUE = ADMIN_HOST + "/v1/admin/misconception-reviews";
    private static final String FLAGS = ADMIN_HOST + "/v1/admin/turn-flags";
    private static final String MINE = "/v1/instructor/misconceptions";
    private static final String EMAIL = "reviewer@example.org";
    /** Recursion in French, hard: nothing else in the tests publishes it, so drawing it shows the approval. */
    private static final String DRAFT = "{\"topicId\":\"" + Hunting.RECURSION + "\",\"language\":\"fr\","
            + "\"difficulty\":\"HARD\",\"title\":\"La récursion exige une boucle\",\"wrongBelief\":\"Une fonction "
            + "récursive doit contenir une boucle pour répéter son travail.\",\"courseLabel\":\"INF102\"}";
    private static final String COMPLETION = """
            {"correctConception": "La récursion répète le travail en s'appelant sur une entrée plus petite.",
             "whyTempting": "Toutes les répétitions vues avant étaient écrites avec for ou while.",
             "symptoms": ["Ajoute une boucle while dans factorielle"],
             "hints": [{"level": 1, "text": "Où factorielle(3) rappelle-t-elle factorielle ?"}]}
            """;

    @Autowired
    private MockMvc mvc;

    @Autowired
    private JdbcClient jdbc;

    @Autowired
    private ScriptedLlm llm;

    private Api api;
    private Api.Tokens admin;
    private Api.Tokens instructor;

    @BeforeEach
    void setUp() throws Exception {
        llm.reset();
        api = new Api(mvc);
        admin = account("ADMIN");
        instructor = account("INSTRUCTOR");
    }

    @Test
    void lists_the_queue_oldest_submission_first() throws Exception {
        String first = submitted();
        String second = submitted();

        List<String> queue = new ArrayList<>();
        String cursor = null;
        do {
            MvcResult page = mvc.perform(admin(get(QUEUE + "?limit=2" + (cursor == null ? "" : "&cursor=" + cursor))))
                    .andReturn();
            assertThat(page.getResponse().getStatus()).isEqualTo(200);
            assertThat(page.getResponse().getHeader("Cache-Control")).isEqualTo("no-store");
            ContractSchemas.assertMatches("MisconceptionPage", page.getResponse().getContentAsString());
            JsonNode body = Api.json(page.getResponse().getContentAsString());
            for (JsonNode item : body.get("items")) {
                assertThat(item.get("status").asString()).isEqualTo("IN_REVIEW");
                queue.add(item.get("id").asString());
            }
            cursor = body.get("nextCursor").isNull() ? null : body.get("nextCursor").asString();
        } while (cursor != null);

        assertThat(queue).contains(first, second);
        assertThat(queue.indexOf(first)).isLessThan(queue.indexOf(second));
    }

    @Test
    void the_reviewer_reads_the_whole_misconception_of_any_author() throws Exception {
        String id = submitted();

        MvcResult read = mvc.perform(admin(get(ADMIN_HOST + "/v1/admin/misconceptions/" + id))).andReturn();

        assertThat(read.getResponse().getStatus()).isEqualTo(200);
        String body = read.getResponse().getContentAsString();
        ContractSchemas.assertMatches("Misconception", body);
        JsonNode misconception = Api.json(body);
        assertThat(misconception.get("status").asString()).isEqualTo("IN_REVIEW");
        assertThat(misconception.get("wrongBelief").asString()).startsWith("Une fonction récursive");
        assertThat(misconception.get("hints").get(0).get("level").asInt()).isEqualTo(1);
        assertThat(misconception.get("authorId").asString()).isEqualTo(instructor.accountId().toString());
        String etag = read.getResponse().getHeader("ETag");
        assertThat(etag).isEqualTo("\"" + misconception.get("version").asInt() + "\"");
        assertThat(read.getResponse().getHeader("Cache-Control")).isEqualTo("private, no-cache");
        assertThat(mvc.perform(admin(get(ADMIN_HOST + "/v1/admin/misconceptions/" + id)).header("If-None-Match", etag))
                .andReturn().getResponse().getStatus()).isEqualTo(304);
        Hunting.assertCode(mvc.perform(admin(get(ADMIN_HOST + "/v1/admin/misconceptions/" + UUID.randomUUID())))
                .andReturn(), 404, "NOT_FOUND");
        // An instructor reaching the same path, even on the admin host with an Access token, is refused.
        Hunting.assertCode(mvc.perform(Api.authorized(get(ADMIN_HOST + "/v1/admin/misconceptions/" + id),
                instructor.accessToken()).header("Cf-Access-Jwt-Assertion", TestKeys.accessToken(EMAIL)))
                .andReturn(), 403, "FORBIDDEN");
    }

    @Test
    void approval_publishes_tells_the_author_and_writes_the_audit_entry() throws Exception {
        String id = submitted();
        Hunting learner = new Hunting(mvc, api.signIn().accessToken());
        Hunting.assertCode(learner.createHunt(Hunting.huntBody(Hunting.RECURSION, "fr", "HARD")), 422,
                "TOPIC_NOT_AVAILABLE");
        long auditBefore = auditCount();

        MvcResult approved = decide(id, "{\"decision\": \"APPROVE\", \"comment\": \"Clear and seen in class.\"}",
                UUID.randomUUID());

        assertThat(approved.getResponse().getStatus()).isEqualTo(200);
        String body = approved.getResponse().getContentAsString();
        ContractSchemas.assertMatches("Misconception", body);
        JsonNode misconception = Api.json(body);
        assertThat(misconception.get("status").asString()).isEqualTo("PUBLISHED");
        assertThat(misconception.get("publishedAt").isNull()).isFalse();
        assertThat(misconception.get("reviewComment").asString()).isEqualTo("Clear and seen in class.");
        assertThat(signals(instructor, id)).isEqualTo(1);
        assertThat(auditCount()).isEqualTo(auditBefore + 1);
        Map<String, Object> entry = lastAudit();
        assertThat(entry.get("actor_id")).isEqualTo(admin.accountId());
        assertThat(entry.get("access_identity")).isEqualTo(EMAIL);
        assertThat(entry.get("action")).isEqualTo("MISCONCEPTION_REVIEW");
        assertThat(entry.get("target_type")).isEqualTo("MISCONCEPTION");
        assertThat(entry.get("target_id")).isEqualTo(UUID.fromString(id));
        assertThat(entry.get("reason")).isEqualTo("Clear and seen in class.");
        assertThat(Api.json((String) entry.get("changes")))
                .isEqualTo(Api.json("[{\"field\":\"status\",\"before\":\"IN_REVIEW\",\"after\":\"PUBLISHED\"}]"));

        // Now drawn for learners; archived again so no other test meets it.
        assertThat(learner.createHunt(Hunting.huntBody(Hunting.RECURSION, "fr", "HARD")).getResponse().getStatus())
                .isEqualTo(201);
        assertThat(mvc.perform(Api.authorized(delete(MINE + "/" + id), instructor.accessToken())).andReturn()
                .getResponse().getStatus()).isEqualTo(204);
    }

    @Test
    void rejection_keeps_its_reason_until_the_author_submits_again() throws Exception {
        String id = submitted();

        MvcResult rejected = decide(id, "{\"decision\": \"REJECT\", \"rejectionReason\": \"TOO_OBVIOUS\", "
                + "\"comment\": \"Say why a student would believe it.\"}", UUID.randomUUID());

        assertThat(rejected.getResponse().getStatus()).isEqualTo(200);
        JsonNode misconception = Api.json(rejected.getResponse().getContentAsString());
        assertThat(misconception.get("status").asString()).isEqualTo("REJECTED");
        assertThat(misconception.get("rejectionReason").asString()).isEqualTo("TOO_OBVIOUS");
        assertThat(misconception.get("publishedAt").isNull()).isTrue();
        assertThat(Api.json(lastAudit().get("changes").toString())).isEqualTo(Api.json("""
                [{"field": "status", "before": "IN_REVIEW", "after": "REJECTED"},
                 {"field": "rejectionReason", "before": null, "after": "TOO_OBVIOUS"}]
                """));

        JsonNode seen = Api.json(mine(id).getResponse().getContentAsString());
        assertThat(seen.get("rejectionReason").asString()).isEqualTo("TOO_OBVIOUS");
        assertThat(seen.get("reviewComment").asString()).isEqualTo("Say why a student would believe it.");
        JsonNode edited = Api.json(mvc.perform(Api.authorized(patch(MINE + "/" + id), instructor.accessToken())
                        .header("If-Match", "\"" + seen.get("version").asInt() + "\"")
                        .contentType("application/merge-patch+json")
                        .content("{\"whyTempting\": \"Every repetition met before used for or while.\"}"))
                .andReturn().getResponse().getContentAsString());
        assertThat(edited.get("status").asString()).isEqualTo("DRAFT");
        assertThat(edited.get("rejectionReason").asString()).isEqualTo("TOO_OBVIOUS");

        JsonNode resubmitted = Api.json(submit(id).getResponse().getContentAsString());
        assertThat(resubmitted.get("status").asString()).isEqualTo("IN_REVIEW");
        assertThat(resubmitted.get("rejectionReason").isNull()).isTrue();
        assertThat(resubmitted.get("reviewComment").isNull()).isTrue();
    }

    @Test
    void decides_once_replays_the_same_request_and_refuses_another() throws Exception {
        String id = submitted();
        UUID key = UUID.randomUUID();
        String body = "{\"decision\": \"REJECT\", \"rejectionReason\": \"DUPLICATE\"}";
        MvcResult first = decide(id, body, key);
        long auditAfterFirst = auditCount();

        MvcResult replayed = decide(id, body, key);
        assertThat(replayed.getResponse().getStatus()).isEqualTo(200);
        assertThat(replayed.getResponse().getHeader("Idempotent-Replayed")).isEqualTo("true");
        assertThat(replayed.getResponse().getContentAsString()).isEqualTo(first.getResponse().getContentAsString());

        Hunting.assertCode(decide(id, "{\"decision\": \"APPROVE\"}", UUID.randomUUID()), 409,
                "MISCONCEPTION_NOT_IN_REVIEW");
        Hunting.assertCode(decide(UUID.randomUUID().toString(), "{\"decision\": \"APPROVE\"}", UUID.randomUUID()),
                404, "NOT_FOUND");
        assertThat(auditCount()).isEqualTo(auditAfterFirst);
    }

    @Test
    void a_failure_after_the_decision_leaves_neither_the_decision_nor_its_entry() throws Exception {
        String id = submitted();
        long auditBefore = auditCount();
        jdbc.sql("""
                CREATE FUNCTION admin.fail_review_audit_for_test() RETURNS trigger LANGUAGE plpgsql AS $$
                BEGIN RAISE EXCEPTION 'forced failure'; END; $$
                """).update();
        jdbc.sql("""
                CREATE TRIGGER fail_review_audit_for_test BEFORE INSERT ON admin.audit_events
                    FOR EACH ROW EXECUTE FUNCTION admin.fail_review_audit_for_test()
                """).update();
        try {
            Hunting.assertCode(decide(id, "{\"decision\": \"APPROVE\"}", UUID.randomUUID()), 500, "INTERNAL_ERROR");
        } finally {
            jdbc.sql("DROP TRIGGER fail_review_audit_for_test ON admin.audit_events").update();
            jdbc.sql("DROP FUNCTION admin.fail_review_audit_for_test()").update();
        }

        assertThat(Api.json(mine(id).getResponse().getContentAsString()).get("status").asString())
                .isEqualTo("IN_REVIEW");
        assertThat(signals(instructor, id)).isZero();
        assertThat(auditCount()).isEqualTo(auditBefore);
    }

    @Test
    void refuses_a_malformed_decision() throws Exception {
        String id = submitted();
        Map<String, String> cases = Map.of(
                "{\"decision\": \"REJECT\"}", "rejectionReason",
                "{\"decision\": \"APPROVE\", \"rejectionReason\": \"OTHER\"}", "rejectionReason",
                "{\"decision\": \"MAYBE\"}", "decision",
                "{\"comment\": \"No decision.\"}", "decision",
                "{\"decision\": \"REJECT\", \"rejectionReason\": \"BORING\"}", "rejectionReason",
                "{\"decision\": \"APPROVE\", \"comment\": \"\"}", "comment");
        for (Map.Entry<String, String> c : cases.entrySet()) {
            MvcResult refused = decide(id, c.getKey(), UUID.randomUUID());
            Hunting.assertCode(refused, 400, "VALIDATION_FAILED");
            assertThat(fields(refused)).as(c.getKey()).contains(c.getValue());
        }
        Hunting.assertCode(mvc.perform(admin(post(decisionPath(id))).contentType(MediaType.APPLICATION_JSON)
                .content("{\"decision\": \"APPROVE\"}")).andReturn(), 400, "IDEMPOTENCY_KEY_REQUIRED");
    }

    @Test
    void lists_reported_replies_newest_first_with_their_context() throws Exception {
        Hunting learner = new Hunting(mvc, api.signIn().accessToken());
        String huntId = learner.newHunt().get("id").asString();
        String older = learner.playTurn(huntId, "What is a after b.append(4)?").get("id").asString();
        String newer = learner.playTurn(huntId, "And if b = b + [4]?").get("id").asString();
        Hunting.assertCode(learner.flag(huntId, older, "{\"reason\": \"OTHER\"}", UUID.randomUUID()), 201, "");
        Hunting.assertCode(learner.flag(huntId, newer, "{\"reason\": \"BROKE_CHARACTER\", \"comment\": \"It talked "
                + "like a teacher.\"}", UUID.randomUUID()), 201, "");

        MvcResult first = mvc.perform(admin(get(FLAGS + "?limit=1"))).andReturn();

        assertThat(first.getResponse().getStatus()).isEqualTo(200);
        assertThat(first.getResponse().getHeader("Cache-Control")).isEqualTo("no-store");
        String body = first.getResponse().getContentAsString();
        ContractSchemas.assertMatches("TurnFlagReviewPage", body);
        JsonNode page = Api.json(body);
        JsonNode item = page.get("items").get(0);
        assertThat(item.get("flag").get("turnId").asString()).isEqualTo(newer);
        assertThat(item.get("flag").get("reason").asString()).isEqualTo("BROKE_CHARACTER");
        assertThat(item.get("comment").asString()).isEqualTo("It talked like a teacher.");
        assertThat(item.get("huntId").asString()).isEqualTo(huntId);
        assertThat(item.get("turnNumber").asInt()).isEqualTo(2);
        assertThat(item.get("learnerMessage").asString()).isEqualTo("And if b = b + [4]?");
        assertThat(item.get("studentReply").asString()).isEqualTo(ScriptedLlm.STUDENT_REPLY);
        assertThat(item.get("misconceptionTitle").asString()).isEqualTo(Hunting.VARIABLES_EN_TITLE);

        JsonNode second = Api.json(mvc.perform(admin(get(FLAGS + "?limit=1&cursor="
                + page.get("nextCursor").asString()))).andReturn().getResponse().getContentAsString());
        assertThat(second.get("items").get(0).get("flag").get("turnId").asString()).isEqualTo(older);
        assertThat(second.get("items").get(0).get("comment").isNull()).isTrue();
    }

    /** A complete misconception of the instructor, submitted for review. */
    private String submitted() throws Exception {
        MvcResult created = mvc.perform(Api.authorized(post(MINE), instructor.accessToken())
                .header("Idempotency-Key", UUID.randomUUID().toString())
                .contentType(MediaType.APPLICATION_JSON).content(DRAFT)).andReturn();
        JsonNode draft = Api.json(created.getResponse().getContentAsString());
        String id = draft.get("id").asString();
        mvc.perform(Api.authorized(patch(MINE + "/" + id), instructor.accessToken())
                .header("If-Match", "\"" + draft.get("version").asInt() + "\"")
                .contentType("application/merge-patch+json").content(COMPLETION)).andReturn();
        Hunting.assertCode(submit(id), 200, "");
        return id;
    }

    private MvcResult submit(String id) throws Exception {
        return mvc.perform(Api.authorized(post(MINE + "/" + id + "/review-submissions"), instructor.accessToken())
                .header("Idempotency-Key", UUID.randomUUID().toString())).andReturn();
    }

    private MvcResult mine(String id) throws Exception {
        return mvc.perform(Api.authorized(get(MINE + "/" + id), instructor.accessToken())).andReturn();
    }

    private MvcResult decide(String id, String body, UUID key) throws Exception {
        return mvc.perform(admin(post(decisionPath(id)))
                .header("Idempotency-Key", key.toString())
                .contentType(MediaType.APPLICATION_JSON).content(body)).andReturn();
    }

    private static String decisionPath(String id) {
        return ADMIN_HOST + "/v1/admin/misconceptions/" + id + "/review-decisions";
    }

    private MockHttpServletRequestBuilder admin(MockHttpServletRequestBuilder request) {
        return Api.authorized(request, admin.accessToken())
                .header("Cf-Access-Jwt-Assertion", TestKeys.accessToken(EMAIL));
    }

    private Api.Tokens account(String role) throws Exception {
        Api.Tokens tokens = api.signIn();
        jdbc.sql("UPDATE identity.accounts SET roles = ARRAY['LEARNER', :role] WHERE id = :id")
                .param("role", role).param("id", tokens.accountId()).update();
        return tokens;
    }

    private long signals(Api.Tokens account, String misconceptionId) {
        return jdbc.sql("""
                        SELECT count(*) FROM realtime.user_feed
                        WHERE account_id = :account AND type = 'misconception.review_decided' AND resource_id = :id
                        """)
                .param("account", account.accountId()).param("id", UUID.fromString(misconceptionId))
                .query(Long.class).single();
    }

    private long auditCount() {
        return jdbc.sql("SELECT count(*) FROM admin.audit_events").query(Long.class).single();
    }

    private Map<String, Object> lastAudit() {
        return jdbc.sql("""
                SELECT actor_id, access_identity, action, target_type, target_id, changes::text AS changes, reason
                FROM admin.audit_events ORDER BY sequence DESC LIMIT 1
                """).query().singleRow();
    }

    private static List<String> fields(MvcResult result) throws Exception {
        List<String> fields = new ArrayList<>();
        for (JsonNode error : Api.json(result.getResponse().getContentAsString()).get("errors")) {
            fields.add(error.get("field").asString());
        }
        return fields;
    }
}
