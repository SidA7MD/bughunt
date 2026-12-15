package app.bughunt.admin;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;

import app.bughunt.identity.SessionsRevoked;
import app.bughunt.support.Api;
import app.bughunt.support.ContractSchemas;
import app.bughunt.support.Hunting;
import app.bughunt.support.IntegrationTest;
import app.bughunt.support.TestKeys;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.event.ApplicationEvents;
import org.springframework.test.context.event.RecordApplicationEvents;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import tools.jackson.databind.JsonNode;

/**
 * Accounts seen by an administrator (docs/modules/admin.md sections 1, 3 and 4): the two-person rule, suspension at
 * once, and the audit entry in the same transaction as the change.
 */
@IntegrationTest
@RecordApplicationEvents
class AccountsApiTest {

    private static final String ACCOUNTS = "https://admin.bughunt.app/v1/admin/accounts";
    private static final String EMAIL = "accounts-admin@example.org";
    private static final String MERGE_PATCH = "application/merge-patch+json";

    @Autowired
    private MockMvc mvc;

    @Autowired
    private JdbcClient jdbc;

    @Autowired
    private ApplicationEvents events;

    private Api api;
    private Api.Tokens admin;

    @BeforeEach
    void setUp() throws Exception {
        api = new Api(mvc);
        admin = api.signIn();
        grant(admin, "ADMIN");
    }

    @Test
    void lists_accounts_newest_first_in_pages_and_finds_one_by_exact_email() throws Exception {
        String email = Api.newEmail();
        Api.Tokens older = api.signIn();
        Api.Tokens newer = api.signIn(email, UUID.randomUUID());

        MvcResult first = mvc.perform(admin(get(ACCOUNTS + "?limit=1"))).andReturn();
        assertThat(first.getResponse().getStatus()).isEqualTo(200);
        assertThat(first.getResponse().getHeader("Cache-Control")).isEqualTo("no-store");
        String body = first.getResponse().getContentAsString();
        ContractSchemas.assertMatches("AdminAccountPage", body);
        JsonNode page = Api.json(body);
        assertThat(page.get("items").get(0).get("id").asString()).isEqualTo(newer.accountId().toString());
        MvcResult second = mvc.perform(admin(get(ACCOUNTS + "?limit=1&cursor=" + page.get("nextCursor").asString())))
                .andReturn();
        assertThat(Api.json(second.getResponse().getContentAsString()).get("items").get(0).get("id").asString())
                .isEqualTo(older.accountId().toString());

        JsonNode found = Api.json(mvc.perform(admin(get(ACCOUNTS).param("email", "  " + email.toUpperCase() + " ")))
                .andReturn().getResponse().getContentAsString());
        assertThat(found.get("items")).hasSize(1);
        assertThat(found.get("items").get(0).get("email").asString()).isEqualTo(email);
        assertThat(found.get("nextCursor").isNull()).isTrue();
        assertThat(Api.json(mvc.perform(admin(get(ACCOUNTS).param("email", "nobody@example.com"))).andReturn()
                .getResponse().getContentAsString()).get("items")).isEmpty();
        Hunting.assertCode(mvc.perform(admin(get(ACCOUNTS).param("email", "not-an-address"))).andReturn(), 400,
                "VALIDATION_FAILED");
    }

    @Test
    void reads_one_account_with_its_etag() throws Exception {
        Api.Tokens learner = api.signIn();

        MvcResult read = mvc.perform(admin(get(ACCOUNTS + "/" + learner.accountId()))).andReturn();

        assertThat(read.getResponse().getStatus()).isEqualTo(200);
        String body = read.getResponse().getContentAsString();
        ContractSchemas.assertMatches("AdminAccount", body);
        JsonNode account = Api.json(body);
        assertThat(account.get("roles").toString()).isEqualTo("[\"LEARNER\"]");
        assertThat(account.get("status").asString()).isEqualTo("ACTIVE");
        String etag = read.getResponse().getHeader("ETag");
        assertThat(etag).isEqualTo("\"" + account.get("version").asLong() + "\"");
        assertThat(mvc.perform(admin(get(ACCOUNTS + "/" + learner.accountId())).header("If-None-Match", etag))
                .andReturn().getResponse().getStatus()).isEqualTo(304);
        Hunting.assertCode(mvc.perform(admin(get(ACCOUNTS + "/" + UUID.randomUUID()))).andReturn(), 404,
                "NOT_FOUND");
    }

    @Test
    void grants_a_role_that_applies_at_the_next_request_and_audits_it() throws Exception {
        Api.Tokens learner = api.signIn();
        assertThat(instructorStatus(learner)).isEqualTo(403);
        long auditBefore = auditCount();

        MvcResult granted = update(learner, "{\"roles\": [\"LEARNER\", \"INSTRUCTOR\"], \"reason\": \"Teaches INF101 "
                + "this term.\"}");

        assertThat(granted.getResponse().getStatus()).isEqualTo(200);
        ContractSchemas.assertMatches("AdminAccount", granted.getResponse().getContentAsString());
        assertThat(Api.json(granted.getResponse().getContentAsString()).get("roles").toString())
                .isEqualTo("[\"LEARNER\",\"INSTRUCTOR\"]");
        assertThat(instructorStatus(learner)).as("same token, roles read at each request").isEqualTo(200);
        assertThat(auditCount()).isEqualTo(auditBefore + 1);
        Map<String, Object> entry = lastAudit();
        assertThat(entry.get("actor_id")).isEqualTo(admin.accountId());
        assertThat(entry.get("access_identity")).isEqualTo(EMAIL);
        assertThat(entry.get("action")).isEqualTo("ACCOUNT_UPDATE");
        assertThat(entry.get("target_type")).isEqualTo("ACCOUNT");
        assertThat(entry.get("target_id")).isEqualTo(learner.accountId());
        assertThat(entry.get("reason")).isEqualTo("Teaches INF101 this term.");
        assertThat(Api.json((String) entry.get("changes")))
                .isEqualTo(Api.json("[{\"field\":\"roles\",\"before\":\"LEARNER\",\"after\":\"LEARNER,INSTRUCTOR\"}]"));
    }

    @Test
    void an_administrator_cannot_change_their_own_roles_or_status_but_another_can() throws Exception {
        long auditBefore = auditCount();
        for (String body : List.of("{\"roles\": [\"LEARNER\"], \"reason\": \"Step down myself.\"}",
                "{\"status\": \"SUSPENDED\", \"reason\": \"Suspend myself.\"}",
                "{\"roles\": [\"LEARNER\", \"INSTRUCTOR\", \"ADMIN\"], \"reason\": \"Grant myself more.\"}")) {
            Hunting.assertCode(update(admin, body), 403, "SELF_ROLE_CHANGE_FORBIDDEN");
        }
        assertThat(auditCount()).isEqualTo(auditBefore);

        Api.Tokens second = api.signIn();
        grant(second, "ADMIN");
        MvcResult removed = mvc.perform(Api.authorized(patch(ACCOUNTS + "/" + admin.accountId()), second.accessToken())
                        .header("Cf-Access-Jwt-Assertion", TestKeys.accessToken("second-admin@example.org"))
                        .header("If-Match", etag(admin))
                        .contentType(MERGE_PATCH)
                        .content("{\"roles\": [\"LEARNER\"], \"reason\": \"Left the team.\"}"))
                .andReturn();
        assertThat(removed.getResponse().getStatus()).isEqualTo(200);
        assertThat(auditCount()).isEqualTo(auditBefore + 1);
        Hunting.assertCode(mvc.perform(admin(get(ACCOUNTS))).andReturn(), 403, "FORBIDDEN");
    }

    @Test
    void suspension_ends_every_session_at_once_and_reactivation_lets_the_account_sign_in_again() throws Exception {
        String email = Api.newEmail();
        Api.Tokens phone = api.signIn(email, UUID.randomUUID());
        Api.Tokens laptop = api.signIn(email, UUID.randomUUID());
        assertThat(api.getMeStatus(phone.accessToken())).isEqualTo(200);
        events.clear();

        MvcResult suspended = update(phone, "{\"status\": \"SUSPENDED\", \"reason\": \"Scripted turns abuse.\"}");

        assertThat(suspended.getResponse().getStatus()).isEqualTo(200);
        assertThat(Api.json(suspended.getResponse().getContentAsString()).get("status").asString())
                .isEqualTo("SUSPENDED");
        assertThat(api.getMeStatus(phone.accessToken())).isEqualTo(401);
        assertThat(api.getMeStatus(laptop.accessToken())).isEqualTo(401);
        assertThat(api.refresh(laptop.refreshToken()).getResponse().getStatus()).isEqualTo(401);
        // The realtime hub closes the streams of these sessions on this event, after commit.
        assertThat(events.stream(SessionsRevoked.class)
                .filter(e -> e.accountId().equals(phone.accountId()))
                .flatMap(e -> e.sessionIds().stream())
                .count()).isEqualTo(2);

        Hunting.assertCode(update(phone, "{\"status\": \"ACTIVE\", \"reason\": \"Appeal accepted.\"}"), 200, "");
        assertThat(api.getMeStatus(api.signIn(email, UUID.randomUUID()).accessToken())).isEqualTo(200);
    }

    @Test
    void a_failure_after_the_change_leaves_neither_the_change_nor_its_entry() throws Exception {
        Api.Tokens learner = api.signIn();
        long auditBefore = auditCount();
        jdbc.sql("""
                CREATE FUNCTION admin.fail_account_audit_for_test() RETURNS trigger LANGUAGE plpgsql AS $$
                BEGIN RAISE EXCEPTION 'forced failure'; END; $$
                """).update();
        jdbc.sql("""
                CREATE TRIGGER fail_account_audit_for_test BEFORE INSERT ON admin.audit_events
                    FOR EACH ROW EXECUTE FUNCTION admin.fail_account_audit_for_test()
                """).update();
        try {
            Hunting.assertCode(update(learner, "{\"status\": \"SUSPENDED\", \"roles\": [\"LEARNER\", \"ADMIN\"], "
                    + "\"reason\": \"Never written.\"}"), 500, "INTERNAL_ERROR");
        } finally {
            jdbc.sql("DROP TRIGGER fail_account_audit_for_test ON admin.audit_events").update();
            jdbc.sql("DROP FUNCTION admin.fail_account_audit_for_test()").update();
        }

        JsonNode account = Api.json(mvc.perform(admin(get(ACCOUNTS + "/" + learner.accountId()))).andReturn()
                .getResponse().getContentAsString());
        assertThat(account.get("status").asString()).isEqualTo("ACTIVE");
        assertThat(account.get("roles").toString()).isEqualTo("[\"LEARNER\"]");
        assertThat(api.getMeStatus(learner.accessToken())).as("sessions kept").isEqualTo(200);
        assertThat(auditCount()).isEqualTo(auditBefore);
    }

    @Test
    void the_same_values_change_nothing_and_are_not_audited() throws Exception {
        Api.Tokens learner = api.signIn();
        String etag = etag(learner);
        long auditBefore = auditCount();

        MvcResult same = update(learner, "{\"roles\": [\"LEARNER\"], \"status\": \"ACTIVE\", \"reason\": \"No-op.\"}");

        assertThat(same.getResponse().getStatus()).isEqualTo(200);
        assertThat(same.getResponse().getHeader("ETag")).isEqualTo(etag);
        assertThat(auditCount()).isEqualTo(auditBefore);
    }

    @Test
    void refuses_a_stale_or_missing_version_and_an_unknown_account() throws Exception {
        Api.Tokens learner = api.signIn();
        String stale = etag(learner);
        Hunting.assertCode(update(learner, "{\"status\": \"SUSPENDED\", \"reason\": \"First change.\"}"), 200, "");

        Hunting.assertCode(send(learner.accountId(), stale, "{\"status\": \"ACTIVE\", \"reason\": \"Stale.\"}"), 412,
                "VERSION_MISMATCH");
        Hunting.assertCode(send(learner.accountId(), null, "{\"status\": \"ACTIVE\", \"reason\": \"No version.\"}"),
                428, "PRECONDITION_REQUIRED");
        Hunting.assertCode(send(UUID.randomUUID(), "\"1\"", "{\"status\": \"ACTIVE\", \"reason\": \"Nobody.\"}"), 404,
                "NOT_FOUND");
    }

    @Test
    void refuses_a_malformed_patch() throws Exception {
        Api.Tokens learner = api.signIn();
        Map<String, String> cases = Map.ofEntries(
                Map.entry("{\"roles\": [\"INSTRUCTOR\"], \"reason\": \"No learner role.\"}", "roles"),
                Map.entry("{\"roles\": [\"LEARNER\", \"OWNER\"], \"reason\": \"Unknown role.\"}", "roles"),
                Map.entry("{\"roles\": [\"LEARNER\", \"LEARNER\"], \"reason\": \"Repeated role.\"}", "roles"),
                Map.entry("{\"roles\": [], \"reason\": \"No role at all.\"}", "roles"),
                Map.entry("{\"roles\": \"LEARNER\", \"reason\": \"Not a list.\"}", "roles"),
                Map.entry("{\"roles\": null, \"reason\": \"Remove the roles.\"}", "roles"),
                Map.entry("{\"status\": \"DELETED\", \"reason\": \"Unknown status.\"}", "status"),
                Map.entry("{\"status\": null, \"reason\": \"Remove the status.\"}", "status"),
                Map.entry("{\"email\": \"new@example.com\", \"reason\": \"Change the address.\"}", "email"),
                Map.entry("{\"status\": \"SUSPENDED\"}", "reason"),
                Map.entry("{\"reason\": \"Only a reason.\"}", "body"));
        for (Map.Entry<String, String> c : cases.entrySet()) {
            MvcResult refused = update(learner, c.getKey());
            Hunting.assertCode(refused, 400, "VALIDATION_FAILED");
            assertThat(fields(refused)).as(c.getKey()).containsExactly(c.getValue());
        }
    }

    private MvcResult update(Api.Tokens target, String body) throws Exception {
        return send(target.accountId(), etag(target), body);
    }

    private MvcResult send(UUID accountId, String ifMatch, String body) throws Exception {
        MockHttpServletRequestBuilder request = admin(patch(ACCOUNTS + "/" + accountId))
                .contentType(MERGE_PATCH).content(body);
        if (ifMatch != null) {
            request.header("If-Match", ifMatch);
        }
        return mvc.perform(request).andReturn();
    }

    private String etag(Api.Tokens account) {
        return "\"" + jdbc.sql("SELECT version FROM identity.accounts WHERE id = :id")
                .param("id", account.accountId()).query(Integer.class).single() + "\"";
    }

    private int instructorStatus(Api.Tokens account) throws Exception {
        return mvc.perform(Api.authorized(get("/v1/instructor/misconceptions"), account.accessToken())).andReturn()
                .getResponse().getStatus();
    }

    private MockHttpServletRequestBuilder admin(MockHttpServletRequestBuilder request) {
        return Api.authorized(request, admin.accessToken())
                .header("Cf-Access-Jwt-Assertion", TestKeys.accessToken(EMAIL));
    }

    private void grant(Api.Tokens account, String role) {
        jdbc.sql("UPDATE identity.accounts SET roles = ARRAY['LEARNER', :role] WHERE id = :id")
                .param("role", role).param("id", account.accountId()).update();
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
