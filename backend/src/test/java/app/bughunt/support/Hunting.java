package app.bughunt.support;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import java.time.Duration;
import java.time.Instant;
import java.util.UUID;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import tools.jackson.databind.JsonNode;

/** Plays hunts through the real API for one signed-in learner. */
public final class Hunting {

    /** Programming, Variables and references: published in the three languages at EASY (seed V4). */
    public static final String VARIABLES = "0194b1c2-2c31-7e50-8b03-c3d4e5f60701";
    /** Programming, Recursion: no published misconception. */
    public static final String RECURSION = "0194b1c2-2c34-7e50-8b03-c3d4e5f60704";
    /** English text of the misconception drawn for VARIABLES, EASY, en. */
    public static final String VARIABLES_EN_TITLE = "Assignment copies the list";

    private static final Duration WAIT = Duration.ofSeconds(15);

    private final MockMvc mvc;
    private final String token;

    public Hunting(MockMvc mvc, String token) {
        this.mvc = mvc;
        this.token = token;
    }

    public static String huntBody(String topicId, String language, String difficulty) {
        return "{\"topicId\":\"" + topicId + "\",\"language\":\"" + language + "\",\"difficulty\":\"" + difficulty
                + "\"}";
    }

    public MvcResult createHunt(String body) throws Exception {
        return mvc.perform(Api.authorized(post("/v1/hunts"), token)
                        .header("Idempotency-Key", UUID.randomUUID().toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andReturn();
    }

    /** A new EASY English hunt on Variables and references; fails the test if it is not created. */
    public JsonNode newHunt() throws Exception {
        MvcResult result = createHunt(huntBody(VARIABLES, "en", "EASY"));
        if (result.getResponse().getStatus() != 201) {
            throw new AssertionError("createHunt answered " + result.getResponse().getStatus() + ": "
                    + result.getResponse().getContentAsString());
        }
        return Api.json(result.getResponse().getContentAsString());
    }

    public MvcResult send(String huntId, String path, String body, UUID key) throws Exception {
        return mvc.perform(Api.authorized(post("/v1/hunts/" + huntId + path), token)
                        .header("Idempotency-Key", key.toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andReturn();
    }

    public MvcResult turn(String huntId, long version, String message) throws Exception {
        return send(huntId, "/turns", "{\"huntVersion\":" + version + ",\"message\":" + quote(message) + "}",
                UUID.randomUUID());
    }

    public MvcResult diagnosis(String huntId, long version, String statement) throws Exception {
        return send(huntId, "/diagnoses",
                "{\"huntVersion\":" + version + ",\"statement\":" + quote(statement) + "}", UUID.randomUUID());
    }

    public MvcResult abandon(String huntId, long version) throws Exception {
        return send(huntId, "/abandonment", "{\"huntVersion\":" + version + "}", UUID.randomUUID());
    }

    public MvcResult hint(String huntId, long version) throws Exception {
        return send(huntId, "/hints", "{\"huntVersion\":" + version + "}", UUID.randomUUID());
    }

    public MvcResult flag(String huntId, String turnId, String body, UUID key) throws Exception {
        return send(huntId, "/turns/" + turnId + "/flags", body, key);
    }

    public MvcResult read(String path) throws Exception {
        return mvc.perform(Api.authorized(get(path), token)).andReturn();
    }

    public MvcResult readIfNoneMatch(String path, String etag) throws Exception {
        return mvc.perform(Api.authorized(get(path), token).header("If-None-Match", etag)).andReturn();
    }

    public JsonNode hunt(String huntId) throws Exception {
        return Api.json(read("/v1/hunts/" + huntId).getResponse().getContentAsString());
    }

    /** Sends a turn and waits until the worker wrote its result. */
    public JsonNode playTurn(String huntId, String message) throws Exception {
        long version = hunt(huntId).get("version").asLong();
        MvcResult accepted = turn(huntId, version, message);
        if (accepted.getResponse().getStatus() != 202) {
            throw new AssertionError("createTurn answered " + accepted.getResponse().getStatus() + ": "
                    + accepted.getResponse().getContentAsString());
        }
        return awaitDone(accepted.getResponse().getHeader("Location"));
    }

    /** Submits a diagnosis and waits for its evaluation. */
    public JsonNode playDiagnosis(String huntId, String statement) throws Exception {
        long version = hunt(huntId).get("version").asLong();
        MvcResult accepted = diagnosis(huntId, version, statement);
        if (accepted.getResponse().getStatus() != 202) {
            throw new AssertionError("createDiagnosis answered " + accepted.getResponse().getStatus() + ": "
                    + accepted.getResponse().getContentAsString());
        }
        return awaitDone(accepted.getResponse().getHeader("Location"));
    }

    /** Reads a turn or diagnosis until it is no longer PENDING. */
    public JsonNode awaitDone(String location) throws Exception {
        Instant deadline = Instant.now().plus(WAIT);
        while (true) {
            JsonNode item = Api.json(read(location).getResponse().getContentAsString());
            if (!"PENDING".equals(item.get("status").asString())) {
                return item;
            }
            if (Instant.now().isAfter(deadline)) {
                throw new AssertionError("Still PENDING after " + WAIT + ": " + location);
            }
            Thread.sleep(25);
        }
    }

    /** The response has this status and this catalogue code. */
    public static void assertCode(MvcResult result, int status, String code) throws Exception {
        String body = result.getResponse().getContentAsString();
        if (result.getResponse().getStatus() != status || !code.equals(Api.json(body).path("code").asString(""))) {
            throw new AssertionError("Expected " + status + " " + code + " but got " + result.getResponse().getStatus()
                    + ": " + body);
        }
    }

    public static String quote(String text) {
        return "\"" + text.replace("\\", "\\\\").replace("\"", "\\\"").replace("\n", "\\n") + "\"";
    }
}
