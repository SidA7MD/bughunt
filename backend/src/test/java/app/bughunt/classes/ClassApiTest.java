package app.bughunt.classes;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import app.bughunt.support.Api;
import app.bughunt.support.ContractSchemas;
import app.bughunt.support.Hunting;
import app.bughunt.support.IntegrationTest;
import app.bughunt.support.ScriptedLlm;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.stream.Collectors;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import tools.jackson.databind.JsonNode;

/**
 * Classes, memberships and the class report (docs/modules/reports-and-classes.md, ADR 0008), with the phase 5 exit
 * criterion: class report privacy (5-play threshold, consent).
 */
@IntegrationTest
class ClassApiTest {

    private static final String CLASSES = "/v1/instructor/classes";
    private static final String MEMBERSHIPS = "/v1/me/class-memberships";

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
        instructor = account("INSTRUCTOR", "Prof Sidi");
    }

    @Test
    void creates_lists_and_reads_classes_of_its_instructor_only() throws Exception {
        MvcResult created = createClass(instructor, "INF101 Group A");

        assertThat(created.getResponse().getStatus()).isEqualTo(201);
        String body = created.getResponse().getContentAsString();
        ContractSchemas.assertMatches("Class", body);
        JsonNode group = Api.json(body);
        String id = group.get("id").asString();
        assertThat(created.getResponse().getHeader("Location")).isEqualTo(CLASSES + "/" + id);
        assertThat(group.get("joinCode").asString()).matches("^[A-HJ-NP-Z2-9]{6}$");
        assertThat(group.get("memberCount").asInt()).isZero();
        assertThat(group.get("memberLimit").asInt()).isEqualTo(200);

        createClass(instructor, "INF101 Group B");
        JsonNode page = Api.json(read(instructor, CLASSES + "?limit=1").getResponse().getContentAsString());
        ContractSchemas.assertMatches("ClassPage", page.toString());
        assertThat(page.get("items").get(0).get("name").asString()).isEqualTo("INF101 Group B");
        JsonNode rest = Api.json(read(instructor, CLASSES + "?limit=1&cursor=" + page.get("nextCursor").asString())
                .getResponse().getContentAsString());
        assertThat(rest.get("items").get(0).get("id").asString()).isEqualTo(id);
        assertThat(Api.json(read(instructor, CLASSES + "/" + id).getResponse().getContentAsString()).get("name")
                .asString()).isEqualTo("INF101 Group A");

        Api.Tokens other = account("INSTRUCTOR", null);
        Hunting.assertCode(read(other, CLASSES + "/" + id), 404, "NOT_FOUND");
        Hunting.assertCode(read(other, CLASSES + "/" + id + "/report"), 404, "NOT_FOUND");
        Hunting.assertCode(read(api.signIn(), CLASSES), 403, "FORBIDDEN");
    }

    @Test
    void joins_with_a_code_once_and_tells_the_instructor() throws Exception {
        JsonNode group = Api.json(createClass(instructor, "INF101").getResponse().getContentAsString());
        String code = group.get("joinCode").asString();
        Api.Tokens learner = account(null, "Aicha");

        Hunting.assertCode(join(learner, "ZZZZZ2", true), 422, "CLASS_JOIN_CODE_INVALID");
        Hunting.assertCode(join(learner, "abc", true), 400, "VALIDATION_FAILED");
        MvcResult joined = join(learner, code, true);

        assertThat(joined.getResponse().getStatus()).isEqualTo(201);
        assertThat(joined.getResponse().getHeader("Location")).isNull();
        String body = joined.getResponse().getContentAsString();
        ContractSchemas.assertMatches("ClassMembership", body);
        JsonNode membership = Api.json(body);
        assertThat(membership.get("className").asString()).isEqualTo("INF101");
        assertThat(membership.get("instructorDisplayName").asString()).isEqualTo("Prof Sidi");
        assertThat(membership.get("consentToShareResults").asBoolean()).isTrue();
        Hunting.assertCode(join(learner, code, false), 409, "ALREADY_CLASS_MEMBER");
        JsonNode mine = Api.json(read(learner, MEMBERSHIPS).getResponse().getContentAsString());
        ContractSchemas.assertMatches("ClassMembershipPage", mine.toString());
        assertThat(mine.get("items")).hasSize(1);
        assertThat(Api.json(read(instructor, CLASSES + "/" + group.get("id").asString()).getResponse()
                .getContentAsString()).get("memberCount").asInt()).isEqualTo(1);
        assertThat(read(instructor, "/v1/sync?since=0").getResponse().getContentAsString())
                .contains("class.member_joined").contains(group.get("id").asString());
    }

    @Test
    void a_class_hunt_needs_a_membership() throws Exception {
        JsonNode group = Api.json(createClass(instructor, "INF101").getResponse().getContentAsString());
        String classBody = classHunt(group.get("id").asString());
        Api.Tokens outsider = account(null, null);

        Hunting.assertCode(new Hunting(mvc, outsider.accessToken()).createHunt(classBody), 404, "NOT_FOUND");

        join(outsider, group.get("joinCode").asString(), false);
        MvcResult created = new Hunting(mvc, outsider.accessToken()).createHunt(classBody);
        assertThat(created.getResponse().getStatus()).isEqualTo(201);
        JsonNode hunt = Api.json(created.getResponse().getContentAsString());
        assertThat(hunt.get("mode").asString()).isEqualTo("CLASS");
        assertThat(hunt.get("classId").asString()).isEqualTo(group.get("id").asString());
    }

    @Test
    void the_class_report_hides_a_misconception_below_five_plays_and_shows_only_consenting_learners()
            throws Exception {
        JsonNode group = Api.json(createClass(instructor, "INF101").getResponse().getContentAsString());
        String classId = group.get("id").asString();
        String code = group.get("joinCode").asString();
        Api.Tokens sharing = account(null, "Aicha");
        Api.Tokens privateOne = account(null, "Moussa");
        join(sharing, code, true);
        String privateMembership = Api.json(join(privateOne, code, false).getResponse().getContentAsString())
                .get("id").asString();

        // Four plays: Aicha fixes it once and gives up once, Moussa gives up twice. Practice hunts never count.
        solve(sharing, classId);
        abandon(sharing, classId);
        abandon(privateOne, classId);
        abandon(privateOne, classId);
        abandon(sharing, null);

        JsonNode four = report(classId);
        assertThat(four.get("memberCount").asInt()).isEqualTo(2);
        assertThat(four.get("consentingMemberCount").asInt()).isEqualTo(1);
        assertThat(four.get("misconceptions")).isEmpty();
        assertThat(four.get("learners")).hasSize(1);
        JsonNode aicha = four.get("learners").get(0);
        assertThat(aicha.get("displayName").asString()).isEqualTo("Aicha");
        assertThat(aicha.get("mastered").asInt()).isEqualTo(1);
        assertThat(aicha.get("blindSpots").asInt()).isZero();
        assertThat(four.toString()).doesNotContain("Moussa").doesNotContain(privateOne.accountId().toString());

        // The fifth play shows the misconception: 2 of 5 spotted (one fixed, one spotted then given up).
        spotThenAbandon(privateOne, classId);
        JsonNode five = report(classId);
        assertThat(five.get("misconceptions")).hasSize(1);
        JsonNode stat = five.get("misconceptions").get(0);
        assertThat(stat.get("title").asString()).isEqualTo(Hunting.VARIABLES_EN_TITLE);
        assertThat(stat.get("plays").asInt()).isEqualTo(5);
        assertThat(stat.get("spottedPercent").asInt()).isEqualTo(40);
        assertThat(stat.get("fixedPercent").asInt()).isEqualTo(20);
        assertThat(five.toString()).doesNotContain("Moussa");

        // Leaving takes the learner and their plays out at once: back under the threshold.
        MvcResult left = mvc.perform(Api.authorized(delete(MEMBERSHIPS + "/" + privateMembership),
                privateOne.accessToken())).andReturn();
        assertThat(left.getResponse().getStatus()).isEqualTo(204);
        JsonNode after = report(classId);
        assertThat(after.get("memberCount").asInt()).isEqualTo(1);
        assertThat(after.get("misconceptions")).isEmpty();
        Hunting.assertCode(mvc.perform(Api.authorized(delete(MEMBERSHIPS + "/" + privateMembership),
                privateOne.accessToken())).andReturn(), 404, "NOT_FOUND");
    }

    @Test
    void withdrawing_consent_by_leaving_removes_the_learner_from_the_report_at_once() throws Exception {
        JsonNode group = Api.json(createClass(instructor, "INF101").getResponse().getContentAsString());
        Api.Tokens learner = account(null, "Aicha");
        String membership = Api.json(join(learner, group.get("joinCode").asString(), true).getResponse()
                .getContentAsString()).get("id").asString();
        assertThat(report(group.get("id").asString()).get("learners")).hasSize(1);

        Api.Tokens stranger = account(null, null);
        Hunting.assertCode(mvc.perform(Api.authorized(delete(MEMBERSHIPS + "/" + membership),
                stranger.accessToken())).andReturn(), 404, "NOT_FOUND");
        mvc.perform(Api.authorized(delete(MEMBERSHIPS + "/" + membership), learner.accessToken())).andReturn();

        JsonNode after = report(group.get("id").asString());
        assertThat(after.get("learners")).isEmpty();
        assertThat(after.get("consentingMemberCount").asInt()).isZero();
    }

    @Test
    void fifty_joins_for_one_seat_add_one_member() throws Exception {
        JsonNode group = Api.json(createClass(instructor, "Seminar").getResponse().getContentAsString());
        jdbc.sql("UPDATE classes.classes SET member_limit = 1 WHERE id = :id::uuid")
                .param("id", group.get("id").asString()).update();
        List<Api.Tokens> learners = new ArrayList<>();
        for (int i = 0; i < 50; i++) {
            learners.add(api.signIn());
        }

        List<MvcResult> results = together(50, i -> () -> join(learners.get(i), group.get("joinCode").asString(), true));

        Map<String, Long> outcomes = results.stream().collect(Collectors.groupingBy(ClassApiTest::outcome,
                Collectors.counting()));
        assertThat(outcomes).containsExactlyInAnyOrderEntriesOf(Map.of("201", 1L, "CLASS_FULL", 49L));
        assertThat(jdbc.sql("SELECT member_count FROM classes.classes WHERE id = :id::uuid")
                .param("id", group.get("id").asString()).query(Integer.class).single()).isEqualTo(1);
    }

    /** BR-16: a deleted learner leaves their classes; a deleted instructor's classes go with them. */
    @Test
    void deleting_an_account_removes_its_memberships_and_its_classes() throws Exception {
        JsonNode group = Api.json(createClass(instructor, "INF101").getResponse().getContentAsString());
        String classId = group.get("id").asString();
        Api.Tokens learner = account(null, "Aicha");
        join(learner, group.get("joinCode").asString(), true);

        deleteAccount(learner);
        assertThat(Api.json(read(instructor, CLASSES + "/" + classId).getResponse().getContentAsString())
                .get("memberCount").asInt()).isZero();
        assertThat(report(classId).get("learners")).isEmpty();

        deleteAccount(instructor);
        assertThat(jdbc.sql("SELECT count(*) FROM classes.classes WHERE id = :id::uuid").param("id", classId)
                .query(Integer.class).single()).isZero();
    }

    private void deleteAccount(Api.Tokens who) throws Exception {
        MvcResult deleted = mvc.perform(Api.authorized(post("/v1/me/account-deletion"), who.accessToken())
                .header("Idempotency-Key", UUID.randomUUID().toString())).andReturn();
        assertThat(deleted.getResponse().getStatus()).isEqualTo(204);
    }

    private JsonNode report(String classId) throws Exception {
        MvcResult result = read(instructor, CLASSES + "/" + classId + "/report");
        assertThat(result.getResponse().getStatus()).isEqualTo(200);
        assertThat(result.getResponse().getHeader("Cache-Control")).isEqualTo("no-store");
        String body = result.getResponse().getContentAsString();
        ContractSchemas.assertMatches("ClassReport", body);
        return Api.json(body);
    }

    private void solve(Api.Tokens who, String classId) throws Exception {
        Hunting player = new Hunting(mvc, who.accessToken());
        String id = start(player, classId);
        llm.verdict("MATCH", "CORRECT");
        player.playDiagnosis(id, "The student believes b = a copies the list");
        llm.corrected(true);
        llm.student(call -> ScriptedLlm.studentJson("Oh! Both names point to the same list.", "AHA", false));
        player.playTurn(id, "b = a gives a second name to the same list object.");
        llm.reset();
        assertThat(player.hunt(id).get("outcome").asString()).isEqualTo("SPOTTED_AND_FIXED");
    }

    private void spotThenAbandon(Api.Tokens who, String classId) throws Exception {
        Hunting player = new Hunting(mvc, who.accessToken());
        String id = start(player, classId);
        llm.verdict("MATCH", "CORRECT");
        player.playDiagnosis(id, "The student believes b = a copies the list");
        llm.reset();
        player.abandon(id, player.hunt(id).get("version").asLong());
        assertThat(player.hunt(id).get("outcome").asString()).isEqualTo("SPOTTED_NOT_FIXED");
    }

    private void abandon(Api.Tokens who, String classId) throws Exception {
        Hunting player = new Hunting(mvc, who.accessToken());
        String id = start(player, classId);
        player.abandon(id, player.hunt(id).get("version").asLong());
    }

    private String start(Hunting player, String classId) throws Exception {
        MvcResult created = player.createHunt(classId == null ? Hunting.huntBody(Hunting.VARIABLES, "en", "EASY")
                : classHunt(classId));
        assertThat(created.getResponse().getStatus()).isEqualTo(201);
        return Api.json(created.getResponse().getContentAsString()).get("id").asString();
    }

    private static String classHunt(String classId) {
        return "{\"topicId\":\"" + Hunting.VARIABLES + "\",\"language\":\"en\",\"difficulty\":\"EASY\",\"classId\":\""
                + classId + "\"}";
    }

    /** A signed-in account with an extra role (or none) and a display name (or none). */
    private Api.Tokens account(String role, String displayName) throws Exception {
        Api.Tokens tokens = api.signIn();
        if (role != null) {
            jdbc.sql("UPDATE identity.accounts SET roles = ARRAY['LEARNER', :role] WHERE id = :id")
                    .param("role", role).param("id", tokens.accountId()).update();
        }
        if (displayName != null) {
            jdbc.sql("UPDATE identity.accounts SET display_name = :name WHERE id = :id")
                    .param("name", displayName).param("id", tokens.accountId()).update();
        }
        return tokens;
    }

    private MvcResult createClass(Api.Tokens who, String name) throws Exception {
        return mvc.perform(Api.authorized(post(CLASSES), who.accessToken())
                .header("Idempotency-Key", UUID.randomUUID().toString())
                .contentType(MediaType.APPLICATION_JSON).content("{\"name\":" + Hunting.quote(name) + "}")).andReturn();
    }

    private MvcResult join(Api.Tokens who, String code, boolean consent) throws Exception {
        return mvc.perform(Api.authorized(post(MEMBERSHIPS), who.accessToken())
                .header("Idempotency-Key", UUID.randomUUID().toString())
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"joinCode\":\"" + code + "\",\"consentToShareResults\":" + consent + "}")).andReturn();
    }

    private MvcResult read(Api.Tokens who, String path) throws Exception {
        return new Hunting(mvc, who.accessToken()).read(path);
    }

    private static List<MvcResult> together(int count, java.util.function.Function<Integer, Callable<MvcResult>> task)
            throws Exception {
        CountDownLatch start = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(count);
        try {
            List<Future<MvcResult>> futures = new ArrayList<>();
            for (int i = 0; i < count; i++) {
                Callable<MvcResult> call = task.apply(i);
                futures.add(pool.submit(() -> {
                    start.await();
                    return call.call();
                }));
            }
            start.countDown();
            List<MvcResult> results = new ArrayList<>();
            for (Future<MvcResult> future : futures) {
                results.add(future.get());
            }
            return results;
        } finally {
            pool.shutdownNow();
        }
    }

    private static String outcome(MvcResult result) {
        try {
            String code = Api.json(result.getResponse().getContentAsString()).path("code").asString("");
            return code.isEmpty() ? Integer.toString(result.getResponse().getStatus()) : code;
        } catch (Exception e) {
            return Integer.toString(result.getResponse().getStatus());
        }
    }
}
