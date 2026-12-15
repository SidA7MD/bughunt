package app.bughunt.admin;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

import app.bughunt.support.Api;
import app.bughunt.support.ContractSchemas;
import app.bughunt.support.IntegrationTest;
import app.bughunt.support.TestKeys;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Date;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/**
 * The administration host (ADR 0007, docs/modules/admin.md section 4): {@code /v1/admin/*} answers only on the admin
 * host, with a Cloudflare Access token the server checks itself and an ADMIN bearer token.
 */
@IntegrationTest
class AdminAccessApiTest {

    private static final String ADMIN_HOST = "https://admin.bughunt.app";
    private static final String SETTINGS = "/v1/admin/settings";
    private static final String EMAIL = "admin@example.org";

    @Autowired
    private MockMvc mvc;

    @Autowired
    private JdbcClient jdbc;

    private Api api;
    private Api.Tokens admin;

    @BeforeEach
    void setUp() throws Exception {
        api = new Api(mvc);
        admin = account("ADMIN");
    }

    @Test
    void reads_the_settings_with_both_tokens_on_the_admin_host() throws Exception {
        MvcResult read = call(get(ADMIN_HOST + SETTINGS), TestKeys.accessToken(EMAIL), admin.accessToken());

        assertThat(read.getResponse().getStatus()).isEqualTo(200);
        String body = read.getResponse().getContentAsString();
        ContractSchemas.assertMatches("Settings", body);
        assertThat(Api.json(body).get("turnLimit").asInt()).isEqualTo(20);
        String etag = read.getResponse().getHeader("ETag");
        assertThat(etag).isEqualTo("\"" + Api.json(body).get("version").asLong() + "\"");
        assertThat(read.getResponse().getHeader("Cache-Control")).isEqualTo("private, no-cache");

        MvcResult again = call(get(ADMIN_HOST + SETTINGS).header("If-None-Match", etag), TestKeys.accessToken(EMAIL),
                admin.accessToken());
        assertThat(again.getResponse().getStatus()).isEqualTo(304);
        assertThat(again.getResponse().getContentAsString()).isEmpty();
    }

    @Test
    void an_admin_route_does_not_exist_on_the_api_host() throws Exception {
        for (String host : List.of("http://localhost", "https://api.bughunt.app", "https://admin.bughunt.app.evil.test")) {
            assertThat(outcome(call(get(host + SETTINGS), TestKeys.accessToken(EMAIL), admin.accessToken())))
                    .as(host).isEqualTo("NOT_FOUND");
            assertThat(outcome(call(delete(host + SETTINGS), TestKeys.accessToken(EMAIL), admin.accessToken())))
                    .as(host + " with a method the route lacks").isEqualTo("NOT_FOUND");
        }
    }

    @Test
    void refuses_a_call_without_an_access_token() throws Exception {
        assertThat(outcome(call(get(ADMIN_HOST + SETTINGS), null, admin.accessToken())))
                .isEqualTo("AUTHENTICATION_REQUIRED");
        assertThat(outcome(call(get(ADMIN_HOST + SETTINGS), " ", admin.accessToken())))
                .isEqualTo("AUTHENTICATION_REQUIRED");
    }

    @Test
    void refuses_an_access_token_it_cannot_trust() throws Exception {
        Instant now = Instant.now();
        List<String> tokens = List.of(
                "not-a-token",
                TestKeys.forgedAccessToken(EMAIL),
                TestKeys.accessToken(EMAIL, c -> c.issuer("https://other-team.cloudflareaccess.com")),
                TestKeys.accessToken(EMAIL, c -> c.audience("another-application")),
                TestKeys.accessToken(EMAIL, c -> c.expirationTime(Date.from(now.minusSeconds(1)))),
                TestKeys.accessToken(EMAIL, c -> c.expirationTime(null)),
                TestKeys.accessToken(EMAIL, c -> c.notBeforeTime(Date.from(now.plus(1, ChronoUnit.HOURS)))),
                TestKeys.accessToken(EMAIL, c -> c.claim("email", null)),
                TestKeys.accessToken(EMAIL, c -> c.claim("email", " ")),
                // An application bearer token is not an Access token.
                admin.accessToken());
        for (String token : tokens) {
            assertThat(outcome(call(get(ADMIN_HOST + SETTINGS), token, admin.accessToken())))
                    .as(token).isEqualTo("TOKEN_INVALID");
        }
    }

    @Test
    void checks_the_access_token_before_the_bearer_token() throws Exception {
        Api.Tokens learner = api.signIn();
        assertThat(outcome(call(get(ADMIN_HOST + SETTINGS), null, learner.accessToken())))
                .isEqualTo("AUTHENTICATION_REQUIRED");
        assertThat(outcome(call(get(ADMIN_HOST + SETTINGS), TestKeys.forgedAccessToken(EMAIL), null)))
                .isEqualTo("TOKEN_INVALID");
    }

    @Test
    void needs_an_active_admin_account_behind_the_access_token() throws Exception {
        String access = TestKeys.accessToken(EMAIL);
        assertThat(outcome(call(get(ADMIN_HOST + SETTINGS), access, null))).isEqualTo("AUTHENTICATION_REQUIRED");
        assertThat(outcome(call(get(ADMIN_HOST + SETTINGS), access, "not-a-token"))).isEqualTo("TOKEN_INVALID");
        assertThat(outcome(call(get(ADMIN_HOST + SETTINGS), access, api.signIn().accessToken())))
                .as("learner").isEqualTo("FORBIDDEN");
        assertThat(outcome(call(get(ADMIN_HOST + SETTINGS), access, account("INSTRUCTOR").accessToken())))
                .as("instructor").isEqualTo("FORBIDDEN");

        jdbc.sql("UPDATE identity.accounts SET status = 'SUSPENDED' WHERE id = :id")
                .param("id", admin.accountId()).update();
        assertThat(outcome(call(get(ADMIN_HOST + SETTINGS), access, admin.accessToken())))
                .isEqualTo("ACCOUNT_SUSPENDED");
    }

    private MvcResult call(MockHttpServletRequestBuilder request, String accessToken, String bearer)
            throws Exception {
        MockHttpServletRequestBuilder built = bearer == null ? Api.app(request) : Api.authorized(request, bearer);
        if (accessToken != null) {
            built.header("Cf-Access-Jwt-Assertion", accessToken);
        }
        return mvc.perform(built).andReturn();
    }

    private Api.Tokens account(String role) throws Exception {
        Api.Tokens tokens = api.signIn();
        jdbc.sql("UPDATE identity.accounts SET roles = ARRAY['LEARNER', :role] WHERE id = :id")
                .param("role", role).param("id", tokens.accountId()).update();
        return tokens;
    }

    private static String outcome(MvcResult result) throws Exception {
        String body = result.getResponse().getContentAsString();
        String code = body.isEmpty() ? "" : Api.json(body).path("code").asString("");
        return code.isEmpty() ? Integer.toString(result.getResponse().getStatus()) : code;
    }
}
