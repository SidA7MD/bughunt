package app.bughunt.admin;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;

import app.bughunt.support.Api;
import app.bughunt.support.ContractSchemas;
import app.bughunt.support.Hunting;
import app.bughunt.support.IntegrationTest;
import app.bughunt.support.ScriptedLlm;
import app.bughunt.support.TestKeys;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import tools.jackson.databind.JsonNode;

/**
 * updateSettings (docs/modules/admin.md sections 2 to 4), and the phase 6 exit criteria it carries: the change has its
 * audit entry in the same transaction, and running hunts keep the limits fixed at their creation.
 */
@IntegrationTest
class SettingsApiTest {

    private static final String SETTINGS = "https://admin.bughunt.app/v1/admin/settings";
    private static final String EMAIL = "settings-admin@example.org";
    private static final String MERGE_PATCH = "application/merge-patch+json";
    private static final Map<String, Integer> DEFAULTS = Map.of("S-01", 20, "S-02", 3, "S-03", 3, "S-04", 60,
            "S-05", 10, "S-06", 10, "S-07", 200, "S-08", 200, "S-09", 3);

    @Autowired
    private MockMvc mvc;

    @Autowired
    private JdbcClient jdbc;

    @Autowired
    private ScriptedLlm llm;

    private Api api;
    private Api.Tokens admin;

    @BeforeEach
    void setUp() throws Exception {
        llm.reset();
        api = new Api(mvc);
        admin = api.signIn();
        jdbc.sql("UPDATE identity.accounts SET roles = ARRAY['LEARNER', 'ADMIN'] WHERE id = :id")
                .param("id", admin.accountId()).update();
    }

    /** Other tests expect the documented defaults: put them back, whatever this test changed. */
    @AfterEach
    void restoreDefaults() {
        DEFAULTS.forEach((key, value) -> jdbc.sql("UPDATE admin.settings SET value = :value WHERE key = :key")
                .param("value", value).param("key", key).update());
    }

    @Test
    void changes_a_setting_and_records_who_why_and_what_in_the_audit() throws Exception {
        String etag = read().getResponse().getHeader("ETag");
        long auditBefore = auditCount();

        MvcResult changed = update(etag, "{\"turnLimit\": 15, \"hintLimit\": 2, \"reason\": \"Shorter hunts for the "
                + "jury demo.\"}");

        assertThat(changed.getResponse().getStatus()).isEqualTo(200);
        String body = changed.getResponse().getContentAsString();
        ContractSchemas.assertMatches("Settings", body);
        JsonNode settings = Api.json(body);
        assertThat(settings.get("turnLimit").asInt()).isEqualTo(15);
        assertThat(settings.get("hintLimit").asInt()).isEqualTo(2);
        assertThat(settings.get("dailyHuntQuota").asInt()).isEqualTo(10);
        assertThat(changed.getResponse().getHeader("ETag"))
                .isEqualTo("\"" + settings.get("version").asLong() + "\"")
                .isNotEqualTo(etag);

        assertThat(auditCount()).isEqualTo(auditBefore + 1);
        Map<String, Object> entry = jdbc.sql("""
                        SELECT actor_id, access_identity, action, target_type, target_id, changes::text AS changes,
                               reason, trace_id
                        FROM admin.audit_events ORDER BY sequence DESC LIMIT 1
                        """).query().singleRow();
        assertThat(entry.get("actor_id")).isEqualTo(admin.accountId());
        assertThat(entry.get("access_identity")).isEqualTo(EMAIL);
        assertThat(entry.get("action")).isEqualTo("SETTINGS_UPDATE");
        assertThat(entry.get("target_type")).isEqualTo("SETTINGS");
        assertThat(entry.get("target_id")).isNull();
        assertThat(entry.get("reason")).isEqualTo("Shorter hunts for the jury demo.");
        // jsonb keeps its own key order: compared as JSON, not as text.
        assertThat(Api.json((String) entry.get("changes")))
                .isEqualTo(Api.json("[{\"field\":\"turnLimit\",\"before\":\"20\",\"after\":\"15\"},"
                        + "{\"field\":\"hintLimit\",\"before\":\"3\",\"after\":\"2\"}]"));
        assertThat((String) entry.get("trace_id")).matches("^[0-9a-f]{32}$");
    }

    @Test
    void a_failure_after_the_change_leaves_neither_the_change_nor_its_entry() throws Exception {
        String etag = read().getResponse().getHeader("ETag");
        long auditBefore = auditCount();
        jdbc.sql("""
                CREATE FUNCTION admin.fail_audit_for_test() RETURNS trigger LANGUAGE plpgsql AS $$
                BEGIN RAISE EXCEPTION 'forced failure'; END; $$
                """).update();
        jdbc.sql("""
                CREATE TRIGGER fail_audit_for_test BEFORE INSERT ON admin.audit_events
                    FOR EACH ROW EXECUTE FUNCTION admin.fail_audit_for_test()
                """).update();
        try {
            MvcResult failed = update(etag, "{\"turnLimit\": 15, \"reason\": \"Never written.\"}");
            Hunting.assertCode(failed, 500, "INTERNAL_ERROR");
        } finally {
            jdbc.sql("DROP TRIGGER fail_audit_for_test ON admin.audit_events").update();
            jdbc.sql("DROP FUNCTION admin.fail_audit_for_test()").update();
        }

        JsonNode settings = Api.json(read().getResponse().getContentAsString());
        assertThat(settings.get("turnLimit").asInt()).isEqualTo(20);
        assertThat(read().getResponse().getHeader("ETag")).isEqualTo(etag);
        assertThat(auditCount()).isEqualTo(auditBefore);
    }

    @Test
    void a_running_hunt_keeps_the_limits_fixed_at_its_creation() throws Exception {
        Api.Tokens learner = api.signIn();
        Hunting hunting = new Hunting(mvc, learner.accessToken());
        JsonNode running = hunting.newHunt();
        String etag = read().getResponse().getHeader("ETag");

        Hunting.assertCode(update(etag, "{\"turnLimit\": 5, \"diagnosisAttemptLimit\": 1, \"hintLimit\": 1, "
                + "\"hintPenaltyPoints\": 50, \"inactivityExpiryMinutes\": 10, \"reason\": \"Tighter limits.\"}"), 200,
                "");

        JsonNode unchanged = hunting.hunt(running.get("id").asString());
        assertThat(unchanged.get("turnLimit").asInt()).isEqualTo(20);
        assertThat(unchanged.get("diagnosisAttemptLimit").asInt()).isEqualTo(3);
        assertThat(unchanged.get("hintLimit").asInt()).isEqualTo(3);
        assertThat(unchanged.get("hintPenalty").asInt()).isEqualTo(10);

        // An action moves the inactivity deadline by S-04 as it was at creation (60 minutes), not the new 10.
        Instant beforeHint = Instant.now();
        MvcResult hint = hunting.hint(running.get("id").asString(), unchanged.get("version").asLong());
        assertThat(hint.getResponse().getStatus()).as(hint.getResponse().getContentAsString()).isEqualTo(201);
        Instant expiresAt = Instant.parse(hunting.hunt(running.get("id").asString()).get("expiresAt").asString());
        assertThat(expiresAt).isAfter(beforeHint.plus(Duration.ofMinutes(59)));

        JsonNode next = hunting.newHunt();
        assertThat(next.get("turnLimit").asInt()).isEqualTo(5);
        assertThat(next.get("diagnosisAttemptLimit").asInt()).isEqualTo(1);
        assertThat(next.get("hintLimit").asInt()).isEqualTo(1);
        assertThat(next.get("hintPenalty").asInt()).isEqualTo(50);
        assertThat(Instant.parse(next.get("expiresAt").asString()))
                .isBefore(Instant.now().plus(Duration.ofMinutes(11)));
    }

    @Test
    void the_same_values_change_nothing_and_are_not_audited() throws Exception {
        String etag = read().getResponse().getHeader("ETag");
        long auditBefore = auditCount();

        MvcResult same = update(etag, "{\"turnLimit\": 20, \"reason\": \"No real change.\"}");

        assertThat(same.getResponse().getStatus()).isEqualTo(200);
        assertThat(same.getResponse().getHeader("ETag")).isEqualTo(etag);
        assertThat(auditCount()).isEqualTo(auditBefore);
    }

    @Test
    void refuses_a_stale_or_missing_version() throws Exception {
        String etag = read().getResponse().getHeader("ETag");
        Hunting.assertCode(update(etag, "{\"turnLimit\": 15, \"reason\": \"First change.\"}"), 200, "");

        Hunting.assertCode(update(etag, "{\"turnLimit\": 16, \"reason\": \"Stale change.\"}"), 412,
                "VERSION_MISMATCH");
        Hunting.assertCode(update(null, "{\"turnLimit\": 16, \"reason\": \"No version.\"}"), 428,
                "PRECONDITION_REQUIRED");
        Hunting.assertCode(update("W/\"1\"", "{\"turnLimit\": 16, \"reason\": \"Weak tag.\"}"), 400,
                "MALFORMED_REQUEST");
    }

    @Test
    void refuses_values_outside_their_bounds_with_every_field() throws Exception {
        String etag = read().getResponse().getHeader("ETag");
        long auditBefore = auditCount();

        MvcResult refused = update(etag, "{\"turnLimit\": 101, \"hintLimit\": -1, \"classMemberLimit\": "
                + "99999999999999999999, \"maxActiveHunts\": 3, \"reason\": \"Out of bounds.\"}");

        Hunting.assertCode(refused, 422, "SETTING_VALUE_INVALID");
        assertThat(fields(refused)).containsExactlyInAnyOrder("turnLimit", "hintLimit", "classMemberLimit");
        assertThat(read().getResponse().getHeader("ETag")).isEqualTo(etag);
        assertThat(auditCount()).isEqualTo(auditBefore);
    }

    @Test
    void refuses_a_malformed_patch() throws Exception {
        String etag = read().getResponse().getHeader("ETag");
        Map<String, List<String>> cases = Map.of(
                "{\"turnLimit\": 15}", List.of("reason"),
                "{\"turnLimit\": 15, \"reason\": \"Shor\"}", List.of("reason"),
                "{\"turnLimit\": 15, \"reason\": null}", List.of("reason"),
                "{\"turnLimit\": 15, \"reason\": 12345}", List.of("reason"),
                "{\"reason\": \"Only a reason.\"}", List.of("body"),
                "{\"turnLimit\": null, \"reason\": \"Remove a setting.\"}", List.of("turnLimit"),
                "{\"turnLimit\": \"15\", \"reason\": \"Text value.\"}", List.of("turnLimit"),
                "{\"turnLimit\": 15.5, \"reason\": \"Decimal value.\"}", List.of("turnLimit"),
                "{\"judgeDemo\": true, \"reason\": \"Unknown field.\"}", List.of("judgeDemo"));
        for (Map.Entry<String, List<String>> c : cases.entrySet()) {
            MvcResult refused = update(etag, c.getKey());
            Hunting.assertCode(refused, 400, "VALIDATION_FAILED");
            assertThat(fields(refused)).as(c.getKey()).containsExactlyElementsOf(c.getValue());
        }
        Hunting.assertCode(update(etag, "[1, 2]"), 400, "MALFORMED_REQUEST");
    }

    private MvcResult read() throws Exception {
        return mvc.perform(admin(get(SETTINGS))).andReturn();
    }

    private MvcResult update(String ifMatch, String body) throws Exception {
        MockHttpServletRequestBuilder request = admin(patch(SETTINGS)).contentType(MERGE_PATCH).content(body);
        if (ifMatch != null) {
            request.header("If-Match", ifMatch);
        }
        return mvc.perform(request).andReturn();
    }

    private MockHttpServletRequestBuilder admin(MockHttpServletRequestBuilder request) {
        return Api.authorized(request, admin.accessToken())
                .header("Cf-Access-Jwt-Assertion", TestKeys.accessToken(EMAIL));
    }

    private long auditCount() {
        return jdbc.sql("SELECT count(*) FROM admin.audit_events").query(Long.class).single();
    }

    private static List<String> fields(MvcResult result) throws Exception {
        List<String> fields = new ArrayList<>();
        for (JsonNode error : Api.json(result.getResponse().getContentAsString()).get("errors")) {
            fields.add(error.get("field").asString());
        }
        return fields;
    }
}
