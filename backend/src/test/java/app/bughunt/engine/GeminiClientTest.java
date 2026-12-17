package app.bughunt.engine;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** The Gemini adapter against a local stub server: request shape, retries, and refusal of unusable answers. */
class GeminiClientTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final String OK = """
            {"candidates":[{"content":{"parts":[{"text":"thinking","thought":true},{"text":"{\\"leak\\":false}"}]},
             "finishReason":"STOP"}]}
            """;

    private HttpServer server;
    private final ConcurrentLinkedQueue<Received> received = new ConcurrentLinkedQueue<>();
    private final AtomicInteger requests = new AtomicInteger();
    private volatile Responder responder;

    @BeforeEach
    void start() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            requests.incrementAndGet();
            received.add(new Received(exchange.getRequestURI().toString(),
                    exchange.getRequestHeaders().getFirst("x-goog-api-key"),
                    new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8)));
            responder.respond(exchange, requests.get());
        });
        server.setExecutor(java.util.concurrent.Executors.newCachedThreadPool());
        server.start();
    }

    @AfterEach
    void stop() {
        server.stop(0);
    }

    @Test
    void sends_the_key_in_a_header_and_the_schema_in_gemini_form() {
        responder = (exchange, n) -> answer(exchange, 200, OK);

        String text = client(Duration.ofSeconds(5), 2).generate(call());

        assertThat(text).isEqualTo("{\"leak\":false}");
        Received request = received.peek();
        assertThat(request.path()).isEqualTo("/v1beta/models/guard-model:generateContent");
        assertThat(request.path()).doesNotContain("test-key");
        assertThat(request.key()).isEqualTo("test-key");
        JsonNode body = JSON.readTree(request.body());
        assertThat(body.at("/systemInstruction/parts/0/text").asString()).isEqualTo("System rules");
        assertThat(body.at("/contents/0/role").asString()).isEqualTo("user");
        assertThat(body.at("/contents/0/parts/0/text").asString()).isEqualTo("Message to review");
        assertThat(body.at("/generationConfig/responseMimeType").asString()).isEqualTo("application/json");
        assertThat(body.at("/generationConfig/responseSchema/type").asString()).isEqualTo("OBJECT");
        assertThat(body.at("/generationConfig/responseSchema/properties/leak/type").asString()).isEqualTo("BOOLEAN");
        assertThat(body.has("tools")).isFalse();
    }

    @Test
    void retries_transient_errors_then_succeeds() {
        responder = (exchange, n) -> {
            if (n < 3) {
                answer(exchange, n == 1 ? 429 : 503, "{}");
            } else {
                answer(exchange, 200, OK);
            }
        };

        assertThat(client(Duration.ofSeconds(5), 2).generate(call())).isEqualTo("{\"leak\":false}");
        assertThat(requests.get()).isEqualTo(3);
    }

    @Test
    void does_not_retry_a_client_error() {
        responder = (exchange, n) -> answer(exchange, 400, "{}");

        assertThatThrownBy(() -> client(Duration.ofSeconds(5), 2).generate(call()))
                .isInstanceOfSatisfying(LlmException.class, e -> assertThat(e.timeout()).isFalse());
        assertThat(requests.get()).isEqualTo(1);
    }

    @Test
    void refuses_a_cut_or_blocked_answer() {
        responder = (exchange, n) -> answer(exchange, 200,
                "{\"candidates\":[{\"content\":{\"parts\":[{\"text\":\"{\\\"le\"}]},\"finishReason\":\"MAX_TOKENS\"}]}");
        assertThatThrownBy(() -> client(Duration.ofSeconds(5), 0).generate(call())).isInstanceOf(LlmException.class);

        responder = (exchange, n) -> answer(exchange, 200, "{\"promptFeedback\":{\"blockReason\":\"SAFETY\"}}");
        assertThatThrownBy(() -> client(Duration.ofSeconds(5), 0).generate(call())).isInstanceOf(LlmException.class);
    }

    @Test
    void reports_a_timeout_after_its_retries() {
        responder = (exchange, n) -> {
            try {
                Thread.sleep(1500);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            answer(exchange, 200, OK);
        };

        assertThatThrownBy(() -> client(Duration.ofMillis(300), 1).generate(call()))
                .isInstanceOfSatisfying(LlmException.class, e -> assertThat(e.timeout()).isTrue());
        assertThat(requests.get()).isEqualTo(2);
    }

    @Test
    void is_not_configured_without_a_key_or_a_model() {
        LlmProperties noKey = new LlmProperties("gemini", " ", "s", "j", "g", "http://localhost", Duration.ofSeconds(1),
                0, Duration.ZERO, 5, Duration.ofSeconds(30), Duration.ZERO);

        assertThat(new GeminiClient(noKey, JSON).configured()).isFalse();
        assertThat(noKey.toString()).doesNotContain("apiKey");
    }

    private GeminiClient client(Duration timeout, int retries) {
        String base = "http://127.0.0.1:" + server.getAddress().getPort() + "/v1beta";
        return new GeminiClient(new LlmProperties("gemini", "test-key", "student-model", "judge-model", "guard-model",
                base, timeout, retries, Duration.ofMillis(10), 5, Duration.ofSeconds(30), Duration.ZERO), JSON);
    }

    private static LlmClient.Call call() {
        return new LlmClient.Call(LlmClient.Model.GUARD, "System rules",
                List.of(new LlmClient.Message(LlmClient.Speaker.LEARNER, "Message to review")),
                Map.of("type", "object", "properties", Map.of("leak", Map.of("type", "boolean")),
                        "required", List.of("leak")),
                0.0, 256);
    }

    private static void answer(HttpExchange exchange, int status, String body) throws IOException {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().set("Content-Type", "application/json");
        exchange.sendResponseHeaders(status, bytes.length);
        try (OutputStream out = exchange.getResponseBody()) {
            out.write(bytes);
        }
    }

    @FunctionalInterface
    private interface Responder {
        void respond(HttpExchange exchange, int requestNumber) throws IOException;
    }

    private record Received(String path, String key, String body) {
    }
}
