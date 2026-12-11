package app.bughunt.identity;

import static app.bughunt.support.Api.app;
import static app.bughunt.support.Api.authorized;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import app.bughunt.support.Api;
import app.bughunt.support.ContractSchemas;
import app.bughunt.support.IntegrationTest;
import app.bughunt.support.MutableClock;
import app.bughunt.support.TestKeys;
import com.nimbusds.jose.JOSEObjectType;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.ECDSASigner;
import com.nimbusds.jose.jwk.ECKey;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.PlainJWT;
import com.nimbusds.jwt.SignedJWT;
import java.time.Duration;
import java.util.Date;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Import;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

/** Access tokens (RFC 8725), refresh rotation, theft detection and the grace window (docs/02 sections 2 and 3). */
@IntegrationTest
@Import(MutableClock.Config.class)
class TokenApiTest {

    @Autowired
    private MockMvc mvc;

    @Autowired
    private MutableClock clock;

    private Api api;

    @BeforeEach
    void setUp() {
        api = new Api(mvc);
    }

    @Test
    void answers_authentication_required_without_a_token() throws Exception {
        mvc.perform(app(get("/v1/me")))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("AUTHENTICATION_REQUIRED"));
    }

    @Test
    void answers_token_expired_after_fifteen_minutes() throws Exception {
        Api.Tokens tokens = api.signIn();
        clock.advance(Duration.ofMinutes(15));

        mvc.perform(authorized(get("/v1/me"), tokens.accessToken()))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("TOKEN_EXPIRED"));
    }

    @Test
    void refuses_tokens_that_are_unreadable_unsigned_or_signed_by_another_key() throws Exception {
        Api.Tokens tokens = api.signIn();
        JWTClaimsSet claims = SignedJWT.parse(tokens.accessToken()).getJWTClaimsSet();
        String unsigned = new PlainJWT(claims).serialize();
        SignedJWT forged = new SignedJWT(
                new JWSHeader.Builder(JWSAlgorithm.ES256).type(JOSEObjectType.JWT).keyID("forged").build(), claims);
        forged.sign(new ECDSASigner(ECKey.parse(TestKeys.otherSigningJwk())));
        String[] parts = tokens.accessToken().split("\\.");
        String tampered = parts[0] + "." + parts[1].substring(0, parts[1].length() - 2) + "AA." + parts[2];

        for (String token : new String[] {"garbage", unsigned, forged.serialize(), tampered}) {
            mvc.perform(authorized(get("/v1/me"), token))
                    .andExpect(status().isUnauthorized())
                    .andExpect(jsonPath("$.code").value("TOKEN_INVALID"));
        }
        mvc.perform(app(get("/v1/me")).header("Authorization", "Basic dXNlcjpwYXNz"))
                .andExpect(jsonPath("$.code").value("TOKEN_INVALID"));
    }

    @Test
    void carries_no_role_and_no_status_in_the_token() throws Exception {
        JWTClaimsSet claims = SignedJWT.parse(api.signIn().accessToken()).getJWTClaimsSet();

        assertThat(claims.getClaims().keySet())
                .containsExactlyInAnyOrder("iss", "aud", "sub", "sid", "jti", "iat", "nbf", "exp");
        assertThat(claims.getExpirationTime().getTime() - claims.getIssueTime().getTime())
                .isEqualTo(Duration.ofMinutes(15).toMillis());
        assertThat(claims.getNotBeforeTime()).isEqualTo(Date.from(claims.getIssueTime().toInstant()));
    }

    @Test
    void rotates_the_refresh_token() throws Exception {
        Api.Tokens first = api.signIn();

        MvcResult refreshed = api.refresh(first.refreshToken());

        assertThat(refreshed.getResponse().getStatus()).isEqualTo(200);
        ContractSchemas.assertMatches("AuthTokens", refreshed.getResponse().getContentAsString());
        Api.Tokens second = Api.Tokens.of(refreshed.getResponse().getContentAsString());
        assertThat(second.refreshToken()).isNotEqualTo(first.refreshToken());
        assertThat(second.accountId()).isEqualTo(first.accountId());
        assertThat(api.getMeStatus(second.accessToken())).isEqualTo(200);
    }

    /** Phase 2 exit criterion: refresh reuse revokes the session. */
    @Test
    void revokes_the_whole_session_when_a_used_refresh_token_comes_back() throws Exception {
        Api.Tokens first = api.signIn();
        Api.Tokens second = Api.Tokens.of(api.refresh(first.refreshToken()).getResponse().getContentAsString());
        Api.Tokens third = Api.Tokens.of(api.refresh(second.refreshToken()).getResponse().getContentAsString());

        MvcResult reuse = api.refresh(first.refreshToken());

        assertThat(reuse.getResponse().getStatus()).isEqualTo(401);
        assertThat(Api.json(reuse.getResponse().getContentAsString()).get("code").asString())
                .isEqualTo("REFRESH_TOKEN_REUSED");
        assertThat(code(api.refresh(third.refreshToken()))).isEqualTo("REFRESH_TOKEN_INVALID");
        assertThat(api.getMeStatus(third.accessToken())).isEqualTo(401);
    }

    /** Phase 2 exit criterion: the grace window returns the same pair. */
    @Test
    void returns_the_same_pair_when_a_lost_refresh_is_replayed_within_thirty_seconds() throws Exception {
        Api.Tokens first = api.signIn();
        String pair = api.refresh(first.refreshToken()).getResponse().getContentAsString();
        clock.advance(Duration.ofSeconds(29));

        MvcResult replay = api.refresh(first.refreshToken());

        assertThat(replay.getResponse().getStatus()).isEqualTo(200);
        Api.Tokens again = Api.Tokens.of(replay.getResponse().getContentAsString());
        Api.Tokens original = Api.Tokens.of(pair);
        assertThat(again.accessToken()).isEqualTo(original.accessToken());
        assertThat(again.refreshToken()).isEqualTo(original.refreshToken());
        assertThat(api.getMeStatus(original.accessToken())).isEqualTo(200);
    }

    @Test
    void treats_a_replay_after_the_grace_window_as_theft() throws Exception {
        Api.Tokens first = api.signIn();
        Api.Tokens second = Api.Tokens.of(api.refresh(first.refreshToken()).getResponse().getContentAsString());
        clock.advance(Duration.ofSeconds(31));

        assertThat(code(api.refresh(first.refreshToken()))).isEqualTo("REFRESH_TOKEN_REUSED");
        assertThat(api.getMeStatus(second.accessToken())).isEqualTo(401);
    }

    @Test
    void treats_a_replay_as_theft_once_the_successor_was_used() throws Exception {
        Api.Tokens first = api.signIn();
        Api.Tokens second = Api.Tokens.of(api.refresh(first.refreshToken()).getResponse().getContentAsString());
        api.refresh(second.refreshToken());

        assertThat(code(api.refresh(first.refreshToken()))).isEqualTo("REFRESH_TOKEN_REUSED");
    }

    @Test
    void refuses_an_unknown_or_expired_refresh_token() throws Exception {
        assertThat(code(api.refresh("A".repeat(43)))).isEqualTo("REFRESH_TOKEN_INVALID");

        Api.Tokens tokens = api.signIn();
        clock.advance(Duration.ofDays(90));
        assertThat(code(api.refresh(tokens.refreshToken()))).isEqualTo("REFRESH_TOKEN_INVALID");
    }

    @Test
    void logout_revokes_the_session_and_its_refresh_token() throws Exception {
        Api.Tokens tokens = api.signIn();

        mvc.perform(authorized(post("/v1/auth/logout"), tokens.accessToken())).andExpect(status().isNoContent());

        assertThat(api.getMeStatus(tokens.accessToken())).isEqualTo(401);
        assertThat(code(api.refresh(tokens.refreshToken()))).isEqualTo("REFRESH_TOKEN_INVALID");
    }

    @Test
    void keeps_other_sessions_of_the_account_after_logout() throws Exception {
        String email = Api.newEmail();
        Api.Tokens phone = api.signIn(email, UUID.randomUUID());
        Api.Tokens laptop = api.signIn(email, UUID.randomUUID());

        mvc.perform(authorized(post("/v1/auth/logout"), phone.accessToken())).andExpect(status().isNoContent());

        assertThat(api.getMeStatus(laptop.accessToken())).isEqualTo(200);
    }

    private static String code(MvcResult result) throws Exception {
        return Api.json(result.getResponse().getContentAsString()).get("code").asString();
    }
}
