package app.bughunt.catalog;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import app.bughunt.support.Api;
import app.bughunt.support.ContractSchemas;
import app.bughunt.support.Hunting;
import app.bughunt.support.IntegrationTest;
import app.bughunt.support.ScriptedLlm;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import tools.jackson.databind.JsonNode;

/**
 * Misconception authoring (docs/modules/misconceptions.md), and the phase 5 exit criterion: an instructor writes a
 * misconception from a real course, plays it as a trial and submits it.
 */
@IntegrationTest
class AuthoringApiTest {

    private static final String BASE = "/v1/instructor/misconceptions";
    /** Programming, Recursion: no published misconception (seed V4). */
    private static final String RECURSION = Hunting.RECURSION;
    private static final String DRAFT = "{\"topicId\":\"" + RECURSION + "\",\"language\":\"en\",\"difficulty\":\"EASY\","
            + "\"title\":\"Recursion needs a loop\",\"wrongBelief\":\"A recursive function must contain a loop to "
            + "repeat its work.\",\"courseLabel\":\"INF102 Algorithms\"}";
    /** What submission and a trial need beyond the draft (docs/modules/misconceptions.md section 3). */
    private static final String COMPLETION = """
            {"correctConception": "Recursion repeats work by calling itself on a smaller input until a base case.",
             "whyTempting": "Every repetition students met before was written with for or while.",
             "symptoms": ["Adds a while loop inside factorial", "Says a function cannot call itself"],
             "hints": [{"level": 1, "text": "Where does factorial(3) call factorial again?"}],
             "conceptTags": ["recursion"]}
            """;
    private static final String TRIAL = "{\"topicId\":\"" + RECURSION + "\",\"language\":\"en\",\"difficulty\":\"EASY\"}";

    @Autowired
    private MockMvc mvc;

    @Autowired
    private ScriptedLlm llm;

    @Autowired
    private JdbcClient jdbc;

    private Api api;
    private Api.Tokens instructor;

    @BeforeEach
    void setUp() throws Exception {
        llm.reset();
        api = new Api(mvc);
        instructor = instructor();
    }

    @Test
    void writes_plays_as_a_trial_and_submits_a_misconception_from_a_real_course() throws Exception {
        Api.Tokens admin = api.signIn();
        jdbc.sql("UPDATE identity.accounts SET roles = ARRAY['LEARNER', 'ADMIN'] WHERE id = :id")
                .param("id", admin.accountId()).update();

        MvcResult created = create(instructor, DRAFT);
        assertThat(created.getResponse().getStatus()).isEqualTo(201);
        String body = created.getResponse().getContentAsString();
        ContractSchemas.assertMatches("Misconception", body);
        JsonNode draft = Api.json(body);
        String id = draft.get("id").asString();
        assertThat(created.getResponse().getHeader("Location")).isEqualTo(BASE + "/" + id);
        assertThat(draft.get("status").asString()).isEqualTo("DRAFT");
        assertThat(draft.get("source").get("kind").asString()).isEqualTo("COURSE");
        assertThat(draft.get("source").get("courseLabel").asString()).isEqualTo("INF102 Algorithms");
        assertThat(draft.get("authorId").asString()).isEqualTo(instructor.accountId().toString());

        // Submission and a trial both list everything missing.
        MvcResult incomplete = submit(instructor, id);
        Hunting.assertCode(incomplete, 422, "MISCONCEPTION_INCOMPLETE");
        assertThat(fields(incomplete)).containsExactly("correctConception", "whyTempting", "symptoms", "hints");
        MvcResult early = trial(instructor, id, TRIAL);
        Hunting.assertCode(early, 422, "MISCONCEPTION_INCOMPLETE");
        assertThat(fields(early)).containsExactly("correctConception", "whyTempting", "symptoms", "hints");

        JsonNode completed = Api.json(update(instructor, id, draft.get("version").asInt(), COMPLETION).getResponse()
                .getContentAsString());
        assertThat(completed.get("version").asInt()).isEqualTo(draft.get("version").asInt() + 1);

        // The trial plays the draft under the hunt rules, never counted.
        MvcResult trial = trial(instructor, id, TRIAL);
        assertThat(trial.getResponse().getStatus()).isEqualTo(201);
        String trialBody = trial.getResponse().getContentAsString();
        ContractSchemas.assertMatches("Hunt", trialBody);
        JsonNode hunt = Api.json(trialBody);
        assertThat(hunt.get("mode").asString()).isEqualTo("TRIAL");
        assertThat(hunt.get("misconception").isNull()).isTrue();
        assertThat(trialBody).doesNotContain("Recursion needs a loop");
        Hunting player = new Hunting(mvc, instructor.accessToken());
        String huntId = hunt.get("id").asString();
        assertThat(player.playTurn(huntId, "How does factorial(3) repeat its work?").get("status").asString())
                .isEqualTo("COMPLETED");
        JsonNode revealed = Api.json(player.abandon(huntId, player.hunt(huntId).get("version").asLong())
                .getResponse().getContentAsString());
        assertThat(revealed.get("misconception").get("title").asString()).isEqualTo("Recursion needs a loop");
        assertThat(revealed.get("misconception").get("correctConception").asString()).startsWith("Recursion repeats");
        assertThat(player.read("/v1/sync?since=0").getResponse().getContentAsString()).doesNotContain("report.updated");
        assertThat(Api.json(player.read("/v1/me/report").getResponse().getContentAsString()).get("misconceptions"))
                .isEmpty();

        MvcResult submitted = submit(instructor, id);
        assertThat(submitted.getResponse().getStatus()).isEqualTo(200);
        ContractSchemas.assertMatches("Misconception", submitted.getResponse().getContentAsString());
        assertThat(Api.json(submitted.getResponse().getContentAsString()).get("status").asString())
                .isEqualTo("IN_REVIEW");
        String adminEvents = new Hunting(mvc, admin.accessToken()).read("/v1/sync?since=0").getResponse()
                .getContentAsString();
        assertThat(adminEvents).contains("admin.review_submitted").contains(id);

        // In review: no longer editable, never drawn.
        Hunting.assertCode(update(instructor, id, completed.get("version").asInt() + 1, "{\"title\":\"New title\"}"),
                409, "MISCONCEPTION_NOT_EDITABLE");
        Hunting.assertCode(submit(instructor, id), 409, "MISCONCEPTION_NOT_EDITABLE");
        Hunting.assertCode(new Hunting(mvc, api.signIn().accessToken())
                .createHunt(Hunting.huntBody(RECURSION, "en", "EASY")), 422, "TOPIC_NOT_AVAILABLE");
    }

    @Test
    void refuses_a_trial_that_does_not_match_the_misconception() throws Exception {
        String id = Api.json(create(instructor, DRAFT).getResponse().getContentAsString()).get("id").asString();

        MvcResult mismatch = trial(instructor, id, "{\"topicId\":\"" + Hunting.VARIABLES
                + "\",\"language\":\"en\",\"difficulty\":\"HARD\",\"classId\":\"" + UUID.randomUUID() + "\"}");

        Hunting.assertCode(mismatch, 400, "VALIDATION_FAILED");
        assertThat(fields(mismatch)).containsExactlyInAnyOrder("topicId", "difficulty", "classId");
        Hunting.assertCode(trial(instructor(), id, TRIAL), 404, "NOT_FOUND");
    }

    @Test
    void validates_the_draft_and_its_patches() throws Exception {
        Hunting.assertCode(create(instructor, "{\"topicId\":\"" + UUID.randomUUID()
                + "\",\"language\":\"en\",\"difficulty\":\"EASY\",\"title\":\"T\",\"wrongBelief\":\"B\"}"), 422,
                "TOPIC_NOT_AVAILABLE");
        MvcResult missing = create(instructor, "{\"language\":\"en\"}");
        Hunting.assertCode(missing, 400, "VALIDATION_FAILED");
        assertThat(fields(missing)).contains("topicId", "difficulty", "title", "wrongBelief");
        MvcResult twoLevelOnes = create(instructor, DRAFT.replace("}", ",\"hints\":[{\"level\":1,\"text\":\"a\"},"
                + "{\"level\":1,\"text\":\"b\"}]}"));
        Hunting.assertCode(twoLevelOnes, 400, "VALIDATION_FAILED");
        assertThat(fields(twoLevelOnes)).containsExactly("hints[1].level");

        JsonNode draft = Api.json(create(instructor, DRAFT).getResponse().getContentAsString());
        String id = draft.get("id").asString();
        int version = draft.get("version").asInt();
        MvcResult notPatchable = update(instructor, id, version, "{\"language\":\"fr\",\"title\":null}");
        Hunting.assertCode(notPatchable, 400, "VALIDATION_FAILED");
        assertThat(fields(notPatchable)).containsExactlyInAnyOrder("language", "title");
        MvcResult tooLong = update(instructor, id, version, "{\"symptoms\":[\"" + "x".repeat(301) + "\"]}");
        Hunting.assertCode(tooLong, 400, "VALIDATION_FAILED");
        assertThat(fields(tooLong)).containsExactly("symptoms[0]");
        Hunting.assertCode(update(instructor, id, version + 1, "{\"title\":\"Other\"}"), 412, "VERSION_MISMATCH");
        MvcResult noIfMatch = mvc.perform(Api.authorized(patch(BASE + "/" + id), instructor.accessToken())
                .contentType("application/merge-patch+json").content("{\"title\":\"Other\"}")).andReturn();
        Hunting.assertCode(noIfMatch, 428, "PRECONDITION_REQUIRED");

        JsonNode cleared = Api.json(update(instructor, id, version, "{\"courseLabel\":null,\"difficulty\":\"HARD\"}")
                .getResponse().getContentAsString());
        assertThat(cleared.get("source").get("courseLabel").isNull()).isTrue();
        assertThat(cleared.get("difficulty").asString()).isEqualTo("HARD");
        assertThat(cleared.get("title").asString()).isEqualTo("Recursion needs a loop");
    }

    @Test
    void another_instructors_misconception_does_not_exist() throws Exception {
        JsonNode draft = Api.json(create(instructor, DRAFT).getResponse().getContentAsString());
        String id = draft.get("id").asString();
        Api.Tokens other = instructor();

        Hunting.assertCode(read(other, BASE + "/" + id), 404, "NOT_FOUND");
        Hunting.assertCode(update(other, id, draft.get("version").asInt(), "{\"title\":\"Mine now\"}"), 404,
                "NOT_FOUND");
        Hunting.assertCode(submit(other, id), 404, "NOT_FOUND");
        Hunting.assertCode(archive(other, id), 404, "NOT_FOUND");
        assertThat(Api.json(read(other, BASE).getResponse().getContentAsString()).get("items")).isEmpty();
        Hunting.assertCode(read(api.signIn(), BASE), 403, "FORBIDDEN");
    }

    @Test
    void lists_newest_first_filters_by_status_and_revalidates_with_an_etag() throws Exception {
        List<String> ids = new ArrayList<>();
        for (int i = 0; i < 3; i++) {
            ids.add(Api.json(create(instructor, DRAFT).getResponse().getContentAsString()).get("id").asString());
        }
        jdbc.sql("UPDATE catalog.misconceptions SET status = 'REJECTED', rejection_reason = 'TOO_OBVIOUS' "
                + "WHERE id = :id::uuid").param("id", ids.getFirst()).update();

        String page = read(instructor, BASE + "?limit=2").getResponse().getContentAsString();
        ContractSchemas.assertMatches("MisconceptionPage", page);
        JsonNode first = Api.json(page);
        assertThat(first.get("items")).hasSize(2);
        assertThat(first.get("items").get(0).get("id").asString()).isEqualTo(ids.get(2));
        JsonNode second = Api.json(read(instructor, BASE + "?limit=2&cursor=" + first.get("nextCursor").asString())
                .getResponse().getContentAsString());
        assertThat(second.get("items")).hasSize(1);
        assertThat(second.get("nextCursor").isNull()).isTrue();
        JsonNode rejected = Api.json(read(instructor, BASE + "?status=REJECTED").getResponse().getContentAsString());
        assertThat(rejected.get("items")).hasSize(1);

        MvcResult one = read(instructor, BASE + "/" + ids.getFirst());
        String etag = one.getResponse().getHeader("ETag");
        assertThat(one.getResponse().getHeader("Cache-Control")).isEqualTo("private, no-cache");
        assertThat(Api.json(one.getResponse().getContentAsString()).get("rejectionReason").asString())
                .isEqualTo("TOO_OBVIOUS");
        assertThat(mvc.perform(Api.authorized(org.springframework.test.web.servlet.request.MockMvcRequestBuilders
                        .get(BASE + "/" + ids.getFirst()), instructor.accessToken()).header("If-None-Match", etag))
                .andReturn().getResponse().getStatus()).isEqualTo(304);

        // A rejected misconception edited goes back to DRAFT.
        JsonNode edited = Api.json(update(instructor, ids.getFirst(), Integer.parseInt(etag.replace("\"", "")),
                "{\"title\":\"Recursion always needs a loop\"}").getResponse().getContentAsString());
        assertThat(edited.get("status").asString()).isEqualTo("DRAFT");
    }

    @Test
    void archives_a_published_misconception_and_deletes_a_draft_with_its_trials() throws Exception {
        JsonNode written = Api.json(create(instructor, DRAFT).getResponse().getContentAsString());
        String draft = written.get("id").asString();
        update(instructor, draft, written.get("version").asInt(), COMPLETION);
        String trialHunt = Api.json(trial(instructor, draft, TRIAL).getResponse().getContentAsString())
                .get("id").asString();

        MvcResult deleted = archive(instructor, draft);
        assertThat(deleted.getResponse().getStatus()).isEqualTo(204);
        Hunting.assertCode(read(instructor, BASE + "/" + draft), 404, "NOT_FOUND");
        Hunting.assertCode(new Hunting(mvc, instructor.accessToken()).read("/v1/hunts/" + trialHunt), 404,
                "NOT_FOUND");

        String published = Api.json(create(instructor, DRAFT).getResponse().getContentAsString()).get("id").asString();
        jdbc.sql("UPDATE catalog.misconceptions SET status = 'PUBLISHED', correct_conception = 'c', why_tempting = 'w',"
                + " symptoms = ARRAY['s'], published_at = now() WHERE id = :id::uuid").param("id", published).update();
        Hunting learner = new Hunting(mvc, api.signIn().accessToken());
        assertThat(learner.createHunt(Hunting.huntBody(RECURSION, "en", "EASY")).getResponse().getStatus())
                .isEqualTo(201);

        assertThat(archive(instructor, published).getResponse().getStatus()).isEqualTo(204);
        assertThat(Api.json(read(instructor, BASE + "/" + published).getResponse().getContentAsString())
                .get("status").asString()).isEqualTo("ARCHIVED");
        Hunting.assertCode(new Hunting(mvc, api.signIn().accessToken())
                .createHunt(Hunting.huntBody(RECURSION, "en", "EASY")), 422, "TOPIC_NOT_AVAILABLE");
        Hunting.assertCode(archive(instructor, published), 409, "MISCONCEPTION_NOT_EDITABLE");
    }

    private Api.Tokens instructor() throws Exception {
        Api.Tokens tokens = api.signIn();
        jdbc.sql("UPDATE identity.accounts SET roles = ARRAY['LEARNER', 'INSTRUCTOR'] WHERE id = :id")
                .param("id", tokens.accountId()).update();
        return tokens;
    }

    private MvcResult create(Api.Tokens who, String body) throws Exception {
        return mvc.perform(Api.authorized(post(BASE), who.accessToken())
                .header("Idempotency-Key", UUID.randomUUID().toString())
                .contentType(MediaType.APPLICATION_JSON).content(body)).andReturn();
    }

    private MvcResult update(Api.Tokens who, String id, int version, String patchBody) throws Exception {
        return mvc.perform(Api.authorized(patch(BASE + "/" + id), who.accessToken())
                .header("If-Match", "\"" + version + "\"")
                .contentType("application/merge-patch+json").content(patchBody)).andReturn();
    }

    private MvcResult submit(Api.Tokens who, String id) throws Exception {
        return mvc.perform(Api.authorized(post(BASE + "/" + id + "/review-submissions"), who.accessToken())
                .header("Idempotency-Key", UUID.randomUUID().toString())).andReturn();
    }

    private MvcResult trial(Api.Tokens who, String id, String body) throws Exception {
        return mvc.perform(Api.authorized(post(BASE + "/" + id + "/trial-hunts"), who.accessToken())
                .header("Idempotency-Key", UUID.randomUUID().toString())
                .contentType(MediaType.APPLICATION_JSON).content(body)).andReturn();
    }

    private MvcResult archive(Api.Tokens who, String id) throws Exception {
        return mvc.perform(Api.authorized(delete(BASE + "/" + id), who.accessToken())).andReturn();
    }

    private MvcResult read(Api.Tokens who, String path) throws Exception {
        return new Hunting(mvc, who.accessToken()).read(path);
    }

    private static List<String> fields(MvcResult result) throws Exception {
        List<String> out = new ArrayList<>();
        Api.json(result.getResponse().getContentAsString()).get("errors").forEach(e -> out.add(e.get("field").asString()));
        return out;
    }
}
