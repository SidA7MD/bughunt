package app.bughunt.appconfig;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.matchesPattern;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import app.bughunt.support.ContractSchemas;
import app.bughunt.support.IntegrationTest;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/** getAppConfig (phase 1) and the rules every operation shares: required headers, version gate, cache, headers. */
@IntegrationTest
class AppConfigApiTest {

    private static final String RATE_LIMIT_POLICY = "^\"[a-z][a-z0-9-]{0,31}\";q=[0-9]{1,9};w=[0-9]{1,6}$";
    private static final String RATE_LIMIT = "^\"[a-z][a-z0-9-]{0,31}\";r=[0-9]{1,9};t=[0-9]{1,6}$";

    @Autowired
    private MockMvc mvc;

    @Autowired
    private JdbcClient jdbc;

    @AfterEach
    void restore_default_settings() {
        jdbc.sql("UPDATE admin.settings SET value = 20 WHERE key = 'S-01'").update();
    }

    @Test
    void returns_the_configuration_with_limits_from_the_settings_table() throws Exception {
        MvcResult result = mvc.perform(config())
                .andExpect(status().isOk())
                .andExpect(content().contentType("application/json"))
                .andExpect(jsonPath("$.minimumVersions.web").value("1.0.0"))
                .andExpect(jsonPath("$.limits.maxMessageLength").value(2000))
                .andExpect(jsonPath("$.limits.maxDiagnosisLength").value(500))
                .andExpect(jsonPath("$.limits.turnLimit").value(20))
                .andExpect(jsonPath("$.limits.diagnosisAttemptLimit").value(3))
                .andExpect(jsonPath("$.limits.hintLimit").value(3))
                .andExpect(jsonPath("$.limits.dailyHuntQuota").value(10))
                .andExpect(jsonPath("$.limits.maxActiveHunts").value(3))
                .andExpect(jsonPath("$.supportedLanguages[0]").value("ar"))
                .andReturn();

        ContractSchemas.assertMatches("AppConfig", result.getResponse().getContentAsString());
    }

    @Test
    void reflects_a_changed_setting_at_once() throws Exception {
        jdbc.sql("UPDATE admin.settings SET value = 30 WHERE key = 'S-01'").update();

        mvc.perform(config()).andExpect(jsonPath("$.limits.turnLimit").value(30));
    }

    @Test
    void is_cacheable_and_answers_not_modified_to_a_matching_etag() throws Exception {
        MvcResult first = mvc.perform(config())
                .andExpect(header().string("Cache-Control", "public, max-age=300"))
                .andExpect(header().string("ETag", matchesPattern("^\"[0-9]+\"$")))
                .andReturn();
        String etag = first.getResponse().getHeader("ETag");

        mvc.perform(config().header("If-None-Match", etag))
                .andExpect(status().isNotModified())
                .andExpect(header().string("ETag", etag))
                .andExpect(content().string(""));
    }

    @Test
    void changes_its_etag_when_a_setting_changes() throws Exception {
        String before = mvc.perform(config()).andReturn().getResponse().getHeader("ETag");
        jdbc.sql("UPDATE admin.settings SET value = 25 WHERE key = 'S-01'").update();

        String after = mvc.perform(config().header("If-None-Match", before))
                .andExpect(status().isOk())
                .andReturn().getResponse().getHeader("ETag");

        assertThat(after).isNotEqualTo(before);
    }

    @Test
    void answers_app_version_unsupported_below_the_minimum_version() throws Exception {
        mvc.perform(get("/v1/app/config").header("X-App-Platform", "WEB").header("X-App-Version", "0.9.9"))
                .andExpect(status().is(426))
                .andExpect(content().contentType("application/problem+json"))
                .andExpect(jsonPath("$.code").value("APP_VERSION_UNSUPPORTED"))
                .andExpect(header().doesNotExist("Upgrade"));
    }

    @Test
    void compares_versions_numerically() throws Exception {
        mvc.perform(get("/v1/app/config").header("X-App-Platform", "WEB").header("X-App-Version", "1.10.0"))
                .andExpect(status().isOk());
    }

    @Test
    void answers_malformed_request_without_platform_or_version_headers() throws Exception {
        mvc.perform(get("/v1/app/config").header("X-App-Version", "1.0.0"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("MALFORMED_REQUEST"));
        mvc.perform(get("/v1/app/config").header("X-App-Platform", "WEB"))
                .andExpect(jsonPath("$.code").value("MALFORMED_REQUEST"));
        mvc.perform(get("/v1/app/config").header("X-App-Platform", "DESKTOP").header("X-App-Version", "1.0.0"))
                .andExpect(jsonPath("$.code").value("MALFORMED_REQUEST"));
        mvc.perform(get("/v1/app/config").header("X-App-Platform", "WEB").header("X-App-Version", "v1"))
                .andExpect(jsonPath("$.code").value("MALFORMED_REQUEST"));
    }

    @Test
    void echoes_a_valid_request_id_and_generates_one_otherwise() throws Exception {
        String id = "0194b1c2-d7e1-730b-9a0e-7e8f900a1b01";
        mvc.perform(config().header("X-Request-Id", id)).andExpect(header().string("X-Request-Id", id));
        mvc.perform(config().header("X-Request-Id", "not-a-uuid"))
                .andExpect(header().string("X-Request-Id", matchesPattern("^[0-9a-f-]{36}$")));
        mvc.perform(get("/v1/nothing-here"))
                .andExpect(status().isNotFound())
                .andExpect(header().string("X-Request-Id", matchesPattern("^[0-9a-f-]{36}$")));
    }

    @Test
    void sends_security_and_rate_limit_headers_and_no_cors_header() throws Exception {
        mvc.perform(config().header("Origin", "https://evil.example"))
                .andExpect(header().string("X-Content-Type-Options", "nosniff"))
                .andExpect(header().string("Referrer-Policy", "no-referrer"))
                .andExpect(header().string("Cross-Origin-Opener-Policy", "same-origin"))
                .andExpect(header().string("Cross-Origin-Resource-Policy", "same-origin"))
                .andExpect(header().exists("Permissions-Policy"))
                .andExpect(header().string("RateLimit-Policy", matchesPattern(RATE_LIMIT_POLICY)))
                .andExpect(header().string("RateLimit", matchesPattern(RATE_LIMIT)))
                .andExpect(header().doesNotExist("Access-Control-Allow-Origin"));
    }

    @Test
    void never_lets_an_error_be_cached() throws Exception {
        mvc.perform(get("/v1/app/config"))
                .andExpect(status().isBadRequest())
                .andExpect(header().string("Cache-Control", "no-store"));
    }

    private static MockHttpServletRequestBuilder config() {
        return get("/v1/app/config").header("X-App-Platform", "WEB").header("X-App-Version", "1.0.0");
    }
}
