package app.bughunt.identity;

import static app.bughunt.support.Api.authorized;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import app.bughunt.realtime.EventType;
import app.bughunt.realtime.Feed;
import app.bughunt.realtime.ResourceType;
import app.bughunt.support.Api;
import app.bughunt.support.ContractSchemas;
import app.bughunt.support.IntegrationTest;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/** getMe, updateMe (merge patch with If-Match) and deleteMyAccount (BR-16, no code since ADR 0013). */
@IntegrationTest
class MeApiTest {

    private static final String MERGE_PATCH = "application/merge-patch+json";

    @Autowired
    private MockMvc mvc;

    @Autowired
    private JdbcClient jdbc;

    @Autowired
    private Feed feed;

    @Autowired
    private PlatformTransactionManager transactions;

    private Api api;

    @BeforeEach
    void setUp() {
        api = new Api(mvc);
    }

    @Test
    void reads_my_account_with_its_address_and_counters() throws Exception {
        String email = Api.newEmail();
        Api.Tokens tokens = api.signIn(email, UUID.randomUUID());

        MvcResult result = mvc.perform(authorized(get("/v1/me"), tokens.accessToken()))
                .andExpect(status().isOk())
                .andExpect(header().string("ETag", "\"1\""))
                .andExpect(header().string("Cache-Control", "private, no-cache"))
                .andExpect(jsonPath("$.email").value(email))
                .andExpect(jsonPath("$.stats.huntsPlayed").value(0))
                .andExpect(jsonPath("$.version").value(1))
                .andReturn();

        ContractSchemas.assertMatches("Me", result.getResponse().getContentAsString());
    }

    @Test
    void answers_not_modified_to_the_current_etag() throws Exception {
        Api.Tokens tokens = api.signIn();

        mvc.perform(authorized(get("/v1/me"), tokens.accessToken()).header("If-None-Match", "\"1\""))
                .andExpect(status().isNotModified())
                .andExpect(content().string(""));
    }

    @Test
    void updates_name_and_language_with_the_version_it_saw() throws Exception {
        Api.Tokens tokens = api.signIn();

        MvcResult result = mvc.perform(update(tokens, "\"1\"", "{\"displayName\":\"Mariem\",\"language\":\"fr\"}"))
                .andExpect(status().isOk())
                .andExpect(header().string("ETag", "\"2\""))
                .andExpect(jsonPath("$.displayName").value("Mariem"))
                .andExpect(jsonPath("$.language").value("fr"))
                .andExpect(jsonPath("$.version").value(2))
                .andReturn();
        ContractSchemas.assertMatches("Me", result.getResponse().getContentAsString());

        mvc.perform(update(tokens, "\"2\"", "{\"language\":\"ar\"}"))
                .andExpect(jsonPath("$.displayName").value("Mariem"))
                .andExpect(jsonPath("$.language").value("ar"));
    }

    @Test
    void answers_version_mismatch_to_a_stale_version_and_precondition_required_without_one() throws Exception {
        Api.Tokens tokens = api.signIn();
        mvc.perform(update(tokens, "\"1\"", "{\"language\":\"fr\"}")).andExpect(status().isOk());

        mvc.perform(update(tokens, "\"1\"", "{\"language\":\"en\"}"))
                .andExpect(status().isPreconditionFailed())
                .andExpect(jsonPath("$.code").value("VERSION_MISMATCH"));
        mvc.perform(authorized(patch("/v1/me"), tokens.accessToken()).contentType(MERGE_PATCH)
                        .content("{\"language\":\"en\"}"))
                .andExpect(status().is(428))
                .andExpect(jsonPath("$.code").value("PRECONDITION_REQUIRED"));
    }

    @Test
    void refuses_an_invalid_change() throws Exception {
        Api.Tokens tokens = api.signIn();

        mvc.perform(update(tokens, "\"1\"", "{}"))
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
        mvc.perform(update(tokens, "\"1\"", "{\"displayName\":\"" + "x".repeat(41) + "\"}"))
                .andExpect(jsonPath("$.errors[0].field").value("displayName"))
                .andExpect(jsonPath("$.errors[0].code").value("TOO_LONG"));
        mvc.perform(update(tokens, "\"1\"", "{\"displayName\":null}"))
                .andExpect(jsonPath("$.errors[0].code").value("INVALID_FORMAT"));
        mvc.perform(update(tokens, "\"1\"", "{\"language\":\"de\"}"))
                .andExpect(jsonPath("$.errors[0].field").value("language"));
        mvc.perform(update(tokens, "\"1\"", "{\"roles\":[\"ADMIN\"]}"))
                .andExpect(jsonPath("$.errors[0].field").value("roles"))
                .andExpect(jsonPath("$.errors[0].code").value("NOT_ALLOWED"));
        mvc.perform(update(tokens, "\"1\"", "{\"display-name\":\"x\"}"))
                .andExpect(jsonPath("$.errors[0].field").value("body"))
                .andExpect(jsonPath("$.errors[0].code").value("NOT_ALLOWED"));
        mvc.perform(authorized(patch("/v1/me"), tokens.accessToken()).header("If-Match", "\"1\"")
                        .contentType("application/json").content("{\"language\":\"fr\"}"))
                .andExpect(jsonPath("$.code").value("MALFORMED_REQUEST"));
        assertThat(api.getMeStatus(tokens.accessToken())).isEqualTo(200);
    }

    @Test
    void requires_an_idempotency_key_to_delete_the_account() throws Exception {
        Api.Tokens tokens = api.signIn();

        mvc.perform(authorized(post("/v1/me/account-deletion"), tokens.accessToken()))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("IDEMPOTENCY_KEY_REQUIRED"));
    }

    @Test
    void deletes_the_account_its_sessions_and_its_data_without_a_code() throws Exception {
        String email = Api.newEmail();
        Api.Tokens tokens = api.signIn(email, UUID.randomUUID());
        Api.Tokens other = api.signIn(email, UUID.randomUUID());
        UUID account = tokens.accountId();
        new TransactionTemplate(transactions).executeWithoutResult(status ->
                feed.publish(account, EventType.REPORT_UPDATED, ResourceType.REPORT, account, null, null));
        jdbc.sql("""
                        INSERT INTO reporting.learner_misconception_results
                            (learner_id, misconception_id, best_result, times_played, last_played_at)
                        VALUES (:learner, :misconception, 'MASTERED', 1, now())
                        """)
                .param("learner", account).param("misconception", UUID.randomUUID()).update();

        mvc.perform(authorized(post("/v1/me/account-deletion"), tokens.accessToken())
                        .header("Idempotency-Key", UUID.randomUUID().toString()))
                .andExpect(status().isNoContent())
                .andExpect(header().string("Idempotent-Replayed", "false"));

        assertThat(count("identity.accounts", "id", account)).isZero();
        assertThat(count("identity.sessions", "account_id", account)).isZero();
        assertThat(count("realtime.user_feed", "account_id", account)).isZero();
        assertThat(count("realtime.feed_counters", "account_id", account)).isZero();
        assertThat(count("reporting.learner_misconception_results", "learner_id", account)).isZero();
        assertThat(api.getMeStatus(other.accessToken())).isEqualTo(401);
        assertThat(api.signIn(email, UUID.randomUUID()).accountId()).isNotEqualTo(account);
    }

    @Test
    void ignores_the_deprecated_code_fields_of_the_deletion_body() throws Exception {
        Api.Tokens tokens = api.signIn();

        mvc.perform(authorized(post("/v1/me/account-deletion"), tokens.accessToken())
                        .header("Idempotency-Key", UUID.randomUUID().toString())
                        .contentType("application/json")
                        .content("{\"otpRequestId\":\"0194b1c2-b5c1-71e9-9e0c-5c6d7e8f9001\",\"code\":\"482913\"}"))
                .andExpect(status().isNoContent());
    }

    private int count(String table, String column, UUID id) {
        return jdbc.sql("SELECT count(*) FROM " + table + " WHERE " + column + " = :id").param("id", id)
                .query(Integer.class).single();
    }

    private static MockHttpServletRequestBuilder update(Api.Tokens tokens, String ifMatch, String body) {
        return authorized(patch("/v1/me"), tokens.accessToken())
                .header("If-Match", ifMatch)
                .contentType(MERGE_PATCH)
                .content(body);
    }
}
