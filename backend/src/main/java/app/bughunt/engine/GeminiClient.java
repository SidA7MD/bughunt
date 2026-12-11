package app.bughunt.engine;

import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Gemini API adapter (ADR 0014): {@code models/{model}:generateContent} with a response schema, the key in the
 * {@code x-goog-api-key} header, never in the URL. Retries transient failures (timeouts, 429, 5xx) with backoff.
 *
 * <p>Logs carry the model role, the HTTP status and a reason code only: never the prompt, the reply or the key.
 */
class GeminiClient implements LlmClient {

    private static final Logger log = LoggerFactory.getLogger(GeminiClient.class);
    private static final Set<Integer> TRANSIENT = Set.of(408, 429, 500, 502, 503, 504);

    private final LlmProperties properties;
    private final JsonMapper json;
    private final HttpClient http;

    GeminiClient(LlmProperties properties, JsonMapper json) {
        this.properties = properties;
        this.json = json;
        this.http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();
    }

    @Override
    public boolean configured() {
        return properties.hasKeyAndModels();
    }

    @Override
    public String generate(Call call) {
        if (!configured()) {
            throw new LlmException("NOT_CONFIGURED", false);
        }
        HttpRequest request = HttpRequest.newBuilder(endpoint(properties.model(call.model())))
                .timeout(properties.timeout())
                .header("Content-Type", "application/json")
                .header("x-goog-api-key", properties.apiKey())
                .POST(HttpRequest.BodyPublishers.ofString(json.writeValueAsString(body(call)), StandardCharsets.UTF_8))
                .build();
        LlmException last = null;
        for (int attempt = 0; attempt <= properties.retries(); attempt++) {
            if (attempt > 0) {
                pause(properties.retryBackoff().multipliedBy(attempt));
            }
            try {
                HttpResponse<String> response = http.send(request, HttpResponse.BodyHandlers.ofString());
                if (response.statusCode() == 200) {
                    return text(response.body(), call.model());
                }
                last = new LlmException("HTTP_" + response.statusCode(), false);
                log.warn("Gemini {} call answered HTTP {}", call.model(), response.statusCode());
                if (!TRANSIENT.contains(response.statusCode())) {
                    throw last;
                }
            } catch (HttpTimeoutException e) {
                last = new LlmException("TIMEOUT", true);
                log.warn("Gemini {} call timed out", call.model());
            } catch (IOException e) {
                last = new LlmException("IO", false);
                log.warn("Gemini {} call failed ({})", call.model(), e.getClass().getSimpleName());
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new LlmException("INTERRUPTED", false);
            }
        }
        throw last;
    }

    private URI endpoint(String model) {
        String base = properties.baseUrl().endsWith("/") ? properties.baseUrl() : properties.baseUrl() + "/";
        return URI.create(base + "models/" + URLEncoder.encode(model, StandardCharsets.UTF_8) + ":generateContent");
    }

    private Map<String, Object> body(Call call) {
        List<Map<String, Object>> contents = new ArrayList<>();
        for (Message message : call.messages()) {
            contents.add(Map.of(
                    "role", message.speaker() == Speaker.LEARNER ? "user" : "model",
                    "parts", List.of(Map.of("text", message.text()))));
        }
        Map<String, Object> generation = new LinkedHashMap<>();
        generation.put("temperature", call.temperature());
        generation.put("maxOutputTokens", call.maxOutputTokens());
        generation.put("responseMimeType", "application/json");
        generation.put("responseSchema", geminiSchema(call.responseSchema()));
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("systemInstruction", Map.of("parts", List.of(Map.of("text", call.system()))));
        body.put("contents", contents);
        body.put("generationConfig", generation);
        return body;
    }

    /** The first candidate's answer, without thought parts. A blocked or cut answer is a failure, never a guess. */
    private String text(String responseBody, Model model) {
        JsonNode root = json.readTree(responseBody);
        JsonNode candidate = root.path("candidates").path(0);
        String finish = candidate.path("finishReason").asString("");
        if (candidate.isMissingNode() || !"STOP".equals(finish)) {
            log.warn("Gemini {} answer unusable (finishReason={}, blocked={})", model,
                    finish.isEmpty() ? "none" : finish, root.path("promptFeedback").has("blockReason"));
            throw new LlmException("NO_ANSWER", false);
        }
        StringBuilder text = new StringBuilder();
        for (JsonNode part : candidate.path("content").path("parts")) {
            if (!part.path("thought").asBoolean(false) && part.has("text")) {
                text.append(part.get("text").asString());
            }
        }
        if (text.isEmpty()) {
            throw new LlmException("EMPTY_ANSWER", false);
        }
        return text.toString();
    }

    /** JSON Schema as the engine writes it, with the upper-case type names of Gemini's schema subset. */
    @SuppressWarnings("unchecked")
    static Object geminiSchema(Object node) {
        if (node instanceof Map<?, ?> map) {
            Map<String, Object> out = new LinkedHashMap<>();
            ((Map<String, Object>) map).forEach((key, value) -> out.put(key,
                    "type".equals(key) && value instanceof String type ? type.toUpperCase(Locale.ROOT)
                            : geminiSchema(value)));
            return out;
        }
        if (node instanceof List<?> list) {
            return list.stream().map(GeminiClient::geminiSchema).toList();
        }
        return node;
    }

    private static void pause(Duration duration) {
        try {
            Thread.sleep(duration);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new LlmException("INTERRUPTED", false);
        }
    }
}
