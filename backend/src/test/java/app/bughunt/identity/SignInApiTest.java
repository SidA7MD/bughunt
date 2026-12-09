package app.bughunt.identity;

import static app.bughunt.support.Api.app;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import app.bughunt.support.Api;
import app.bughunt.support.ContractSchemas;
import app.bughunt.support.IntegrationTest;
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

/** signIn (ADR 0013): e-mail address only, one session per installation, five at most. */
@IntegrationTest
class SignInApiTest {

    @Autowired
    private MockMvc mvc;

    @Autowired
    private JdbcClient jdbc;

    private Api api;

    @BeforeEach
    void setUp() {
        api = new Api(mvc);
    }

    @Test
    void creates_a_learner_account_on_first_sign_in() throws Exception {
        String email = Api.newEmail();
        MvcResult result = mvc.perform(app(post("/v1/auth/sign-ins"))
                        .header("Accept-Language", "ar")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(Api.signInBody(email, UUID.randomUUID())))
                .andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(jsonPath("$.account.roles[0]").value("LEARNER"))
                .andExpect(jsonPath("$.account.roles.length()").value(1))
                .andExpect(jsonPath("$.account.status").value("ACTIVE"))
                .andExpect(jsonPath("$.account.language").value("ar"))
                .andExpect(jsonPath("$.account.displayName").isEmpty())
                .andReturn();

        ContractSchemas.assertMatches("AuthTokens", result.getResponse().getContentAsString());
    }

    @Test
    void finds_the_same_account_whatever_the_case_of_the_address() throws Exception {
        String email = Api.newEmail();
        UUID first = api.signIn(email, UUID.randomUUID()).accountId();

        UUID second = api.signIn(email.toUpperCase(), UUID.randomUUID()).accountId();

        assertThat(second).isEqualTo(first);
    }

    @Test
    void never_stores_the_address_in_clear() throws Exception {
        String email = Api.newEmail();
        UUID account = api.signIn(email, UUID.randomUUID()).accountId();

        String stored = jdbc.sql("SELECT email_encrypted FROM identity.accounts WHERE id = :id")
                .param("id", account).query(String.class).single();
        assertThat(stored).doesNotContain(email).doesNotContain("example.com");
    }

    @Test
    void refuses_an_invalid_address_and_a_missing_device() throws Exception {
        mvc.perform(app(post("/v1/auth/sign-ins"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(Api.signInBody("not an address", UUID.randomUUID())))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
                .andExpect(jsonPath("$.errors[0].field").value("email"))
                .andExpect(jsonPath("$.errors[0].code").value("INVALID_FORMAT"));
        mvc.perform(app(post("/v1/auth/sign-ins"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"" + Api.newEmail() + "\"}"))
                .andExpect(jsonPath("$.errors[0].field").value("device"))
                .andExpect(jsonPath("$.errors[0].code").value("REQUIRED"));
    }

    @Test
    void replaces_the_session_of_the_same_installation() throws Exception {
        String email = Api.newEmail();
        UUID installation = UUID.randomUUID();
        Api.Tokens first = api.signIn(email, installation);

        Api.Tokens second = api.signIn(email, installation);

        assertThat(api.getMeStatus(first.accessToken())).isEqualTo(401);
        assertThat(api.getMeStatus(second.accessToken())).isEqualTo(200);
    }

    @Test
    void keeps_at_most_five_active_sessions_and_revokes_the_oldest() throws Exception {
        String email = Api.newEmail();
        List<Api.Tokens> sessions = new ArrayList<>();
        for (int i = 0; i < 6; i++) {
            sessions.add(api.signIn(email, UUID.randomUUID()));
        }

        assertThat(api.getMeStatus(sessions.get(0).accessToken())).isEqualTo(401);
        for (int i = 1; i < 6; i++) {
            assertThat(api.getMeStatus(sessions.get(i).accessToken())).isEqualTo(200);
        }
        assertThat(jdbc.sql("SELECT count(*) FROM identity.sessions WHERE account_id = :id AND revoked_at IS NULL")
                .param("id", sessions.get(0).accountId()).query(Integer.class).single()).isEqualTo(5);
    }

    @Test
    void refuses_a_suspended_account() throws Exception {
        String email = Api.newEmail();
        UUID account = api.signIn(email, UUID.randomUUID()).accountId();
        jdbc.sql("UPDATE identity.accounts SET status = 'SUSPENDED' WHERE id = :id").param("id", account).update();

        mvc.perform(app(post("/v1/auth/sign-ins"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(Api.signInBody(email, UUID.randomUUID())))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("ACCOUNT_SUSPENDED"));
    }
}
