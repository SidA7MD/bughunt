package app.bughunt.support;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import java.util.UUID;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** Calls through the real API, with the headers every operation requires. */
public final class Api {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    private final MockMvc mvc;

    public Api(MockMvc mvc) {
        this.mvc = mvc;
    }

    public static MockHttpServletRequestBuilder app(MockHttpServletRequestBuilder request) {
        return request.header("X-App-Platform", "WEB").header("X-App-Version", "1.0.0");
    }

    public static MockHttpServletRequestBuilder authorized(MockHttpServletRequestBuilder request, String accessToken) {
        return app(request).header("Authorization", "Bearer " + accessToken);
    }

    public static String signInBody(String email, UUID installationId) {
        return "{\"email\":\"" + email + "\",\"device\":{\"installationId\":\"" + installationId
                + "\",\"platform\":\"WEB\",\"appVersion\":\"1.0.2\"}}";
    }

    /** A fresh address for each call, so tests never share an account. */
    public static String newEmail() {
        return "learner-" + UUID.randomUUID() + "@example.com";
    }

    public Tokens signIn(String email, UUID installationId) throws Exception {
        MvcResult result = mvc.perform(app(post("/v1/auth/sign-ins"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(signInBody(email, installationId)))
                .andReturn();
        if (result.getResponse().getStatus() != 200) {
            throw new AssertionError("Sign-in answered " + result.getResponse().getStatus() + ": "
                    + result.getResponse().getContentAsString());
        }
        return Tokens.of(result.getResponse().getContentAsString());
    }

    public Tokens signIn() throws Exception {
        return signIn(newEmail(), UUID.randomUUID());
    }

    public MvcResult refresh(String refreshToken) throws Exception {
        return mvc.perform(app(post("/v1/auth/token-refreshes"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"refreshToken\":\"" + refreshToken + "\"}"))
                .andReturn();
    }

    public int getMeStatus(String accessToken) throws Exception {
        return mvc.perform(authorized(get("/v1/me"), accessToken)).andReturn().getResponse().getStatus();
    }

    public static JsonNode json(String body) {
        return JSON.readTree(body);
    }

    public record Tokens(String accessToken, String refreshToken, UUID accountId, String body) {

        public static Tokens of(String body) {
            JsonNode node = JSON.readTree(body);
            return new Tokens(node.get("accessToken").asString(), node.get("refreshToken").asString(),
                    UUID.fromString(node.get("account").get("id").asString()), body);
        }
    }
}
