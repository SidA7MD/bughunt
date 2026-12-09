package app.bughunt.realtime.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import app.bughunt.realtime.EventType;
import app.bughunt.realtime.Feed;
import app.bughunt.realtime.ResourceType;
import app.bughunt.support.Api;
import app.bughunt.support.ContractSchemas;
import app.bughunt.support.TestDatabase;
import app.bughunt.support.TestKeys;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;

/**
 * streamEvents and syncEvents over real HTTP (docs/06-realtime.md), with phase 2 exit criteria: a signal of a
 * rolled-back transaction is never delivered; a resume with Last-Event-ID after a forced disconnect loses nothing.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "bughunt.rate-limits.address.quota=100000",
        "bughunt.rate-limits.account.quota=100000",
        "bughunt.realtime.keepalive=PT1S"})
@Import(TestDatabase.class)
@ContextConfiguration(initializers = TestKeys.class)
class RealtimeApiTest {

    private static final Duration WAIT = Duration.ofSeconds(10);

    @LocalServerPort
    private int port;

    @Autowired
    private Feed feed;

    @Autowired
    private FeedStore store;

    @Autowired
    private StreamHub hub;

    @Autowired
    private JdbcClient jdbc;

    @Autowired
    private PlatformTransactionManager transactionManager;

    private final HttpClient http = HttpClient.newHttpClient();
    private final List<SseClient> clients = new ArrayList<>();
    private TransactionTemplate transactions;
    private String baseUrl;

    @BeforeEach
    void setUp() {
        baseUrl = "http://localhost:" + port;
        transactions = new TransactionTemplate(transactionManager);
    }

    @AfterEach
    void closeClients() throws Exception {
        for (SseClient client : clients) {
            client.close();
        }
    }

    @Test
    void opens_a_stream_with_the_headers_of_the_contract() throws Exception {
        Api.Tokens tokens = signIn();
        SseClient stream = open(tokens, null);

        assertThat(stream.response().statusCode()).isEqualTo(200);
        assertThat(stream.response().headers().firstValue("Content-Type").orElseThrow()).startsWith("text/event-stream");
        assertThat(stream.response().headers().firstValue("Cache-Control")).hasValue("no-store");
        assertThat(stream.response().headers().firstValue("X-Accel-Buffering")).hasValue("no");
        assertThat(stream.nextComment(WAIT).comment()).isEqualTo("open");
    }

    @Test
    void refuses_a_stream_without_a_token() throws Exception {
        HttpResponse<String> response = http.send(HttpRequest.newBuilder(URI.create(baseUrl + "/v1/events"))
                .header("X-App-Platform", "WEB").header("X-App-Version", "1.0.0").GET().build(),
                HttpResponse.BodyHandlers.ofString());

        assertThat(response.statusCode()).isEqualTo(401);
        assertThat(response.body()).contains("AUTHENTICATION_REQUIRED");
    }

    @Test
    void delivers_a_signal_with_ids_only_as_the_contract_describes() throws Exception {
        Api.Tokens tokens = signIn();
        SseClient stream = open(tokens, null);
        UUID turn = UUID.randomUUID();
        UUID hunt = UUID.randomUUID();

        committed(tokens.accountId(), EventType.TURN_COMPLETED, ResourceType.TURN, turn, hunt, 10);

        SseClient.Frame frame = stream.nextEvent(WAIT);
        assertThat(frame.id()).isEqualTo("1");
        assertThat(frame.event()).isEqualTo("turn.completed");
        ContractSchemas.assertMatches("RealtimeEvent", frame.data());
        JsonNode data = Api.json(frame.data());
        assertThat(data.get("sequence").asLong()).isEqualTo(1);
        assertThat(data.get("resourceId").asString()).isEqualTo(turn.toString());
        assertThat(data.get("parentId").asString()).isEqualTo(hunt.toString());
        assertThat(data.get("resourceVersion").asInt()).isEqualTo(10);
    }

    /** Phase 2 exit criterion. */
    @Test
    void never_delivers_a_signal_written_in_a_rolled_back_transaction() throws Exception {
        Api.Tokens tokens = signIn();
        SseClient stream = open(tokens, null);
        UUID rolledBack = UUID.randomUUID();
        UUID kept = UUID.randomUUID();

        transactions.executeWithoutResult(status -> {
            feed.publish(tokens.accountId(), EventType.TURN_COMPLETED, ResourceType.TURN, rolledBack, null, null);
            status.setRollbackOnly();
        });
        committed(tokens.accountId(), EventType.TURN_FAILED, ResourceType.TURN, kept, null, null);

        SseClient.Frame frame = stream.nextEvent(WAIT);
        assertThat(Api.json(frame.data()).get("resourceId").asString()).isEqualTo(kept.toString());
        assertThat(frame.id()).as("the rolled-back sequence is reused, never skipped").isEqualTo("1");
        assertThat(stream.nextEvent(Duration.ofSeconds(2))).isNull();
        assertThat(jdbc.sql("SELECT count(*) FROM realtime.user_feed WHERE resource_id = :id")
                .param("id", rolledBack).query(Integer.class).single()).isZero();
    }

    /** Phase 2 exit criterion. */
    @Test
    void resumes_after_a_forced_disconnect_without_gap_or_duplicate() throws Exception {
        Api.Tokens tokens = signIn();
        SseClient first = open(tokens, null);
        publishMany(tokens.accountId(), 2);
        assertThat(ids(first.events(2, WAIT))).containsExactly("1", "2");

        first.close();
        publishMany(tokens.accountId(), 3);
        SseClient resumed = open(tokens, "2");
        assertThat(ids(resumed.events(3, WAIT))).containsExactly("3", "4", "5");

        publishMany(tokens.accountId(), 1);
        assertThat(ids(resumed.events(1, WAIT))).containsExactly("6");
        assertThat(resumed.nextEvent(Duration.ofSeconds(2))).isNull();
    }

    @Test
    void sends_only_new_events_without_last_event_id() throws Exception {
        Api.Tokens tokens = signIn();
        publishMany(tokens.accountId(), 2);

        SseClient stream = open(tokens, null);
        publishMany(tokens.accountId(), 1);

        assertThat(ids(stream.events(1, WAIT))).containsExactly("3");
    }

    @Test
    void keeps_the_connection_alive_with_a_comment() throws Exception {
        SseClient stream = open(signIn(), null);
        stream.nextComment(WAIT);

        assertThat(stream.nextComment(WAIT).comment()).isEqualTo("keepalive");
    }

    @Test
    void closes_the_oldest_of_four_streams() throws Exception {
        String email = Api.newEmail();
        Api.Tokens tokens = signIn(email);
        SseClient oldest = open(tokens, null);
        open(tokens, null);
        open(tokens, null);

        open(tokens, null);

        assertThat(oldest.nextEvent(WAIT)).isSameAs(SseClient.END);
        assertThat(hub.openStreams(tokens.accountId())).isEqualTo(StreamHub.MAX_STREAMS_PER_ACCOUNT);
    }

    @Test
    void closes_the_streams_of_a_session_on_logout() throws Exception {
        Api.Tokens tokens = signIn();
        SseClient stream = open(tokens, null);

        HttpResponse<String> logout = http.send(HttpRequest.newBuilder(URI.create(baseUrl + "/v1/auth/logout"))
                .header("Authorization", "Bearer " + tokens.accessToken())
                .header("X-App-Platform", "WEB").header("X-App-Version", "1.0.0")
                .POST(HttpRequest.BodyPublishers.noBody()).build(), HttpResponse.BodyHandlers.ofString());

        assertThat(logout.statusCode()).isEqualTo(204);
        assertThat(stream.nextEvent(WAIT)).isSameAs(SseClient.END);
    }

    @Test
    void syncs_events_after_a_sequence_in_pages() throws Exception {
        Api.Tokens tokens = signIn();
        publishMany(tokens.accountId(), 5);

        HttpResponse<String> page = sync(tokens, "since=1&limit=3");

        assertThat(page.statusCode()).isEqualTo(200);
        assertThat(page.headers().firstValue("Cache-Control")).hasValue("no-store");
        ContractSchemas.assertMatches("SyncPage", page.body());
        JsonNode body = Api.json(page.body());
        assertThat(body.get("events").size()).isEqualTo(3);
        assertThat(body.get("events").get(0).get("sequence").asLong()).isEqualTo(2);
        assertThat(body.get("hasMore").asBoolean()).isTrue();
        assertThat(body.get("resyncRequired").asBoolean()).isFalse();

        JsonNode last = Api.json(sync(tokens, "since=4").body());
        assertThat(last.get("events").size()).isEqualTo(1);
        assertThat(last.get("hasMore").asBoolean()).isFalse();
    }

    @Test
    void asks_for_a_resync_after_the_thirty_day_retention() throws Exception {
        Api.Tokens tokens = signIn();
        publishMany(tokens.accountId(), 3);
        jdbc.sql("UPDATE realtime.user_feed SET occurred_at = now() - interval '31 days' "
                        + "WHERE account_id = :account AND sequence <= 2")
                .param("account", tokens.accountId()).update();
        store.purge();

        JsonNode page = Api.json(sync(tokens, "since=0").body());

        assertThat(page.get("resyncRequired").asBoolean()).isTrue();
        assertThat(page.get("events").size()).isEqualTo(1);
        assertThat(page.get("events").get(0).get("sequence").asLong()).isEqualTo(3);
        assertThat(Api.json(sync(tokens, "since=2").body()).get("resyncRequired").asBoolean()).isFalse();
    }

    @Test
    void refuses_a_sync_limit_out_of_range() throws Exception {
        HttpResponse<String> response = sync(signIn(), "limit=201");

        assertThat(response.statusCode()).isEqualTo(400);
        assertThat(Api.json(response.body()).get("errors").get(0).get("field").asString()).isEqualTo("limit");
    }

    @Test
    void refuses_to_publish_outside_a_transaction() {
        assertThatThrownBy(() -> feed.publish(UUID.randomUUID(), EventType.REPORT_UPDATED, ResourceType.REPORT,
                UUID.randomUUID(), null, null)).isInstanceOf(IllegalStateException.class);
    }

    @Test
    void numbers_concurrent_signals_without_gap() throws Exception {
        UUID account = UUID.randomUUID();
        ExecutorService pool = Executors.newFixedThreadPool(10);
        List<Future<?>> writes = new ArrayList<>();
        try {
            for (int i = 0; i < 50; i++) {
                writes.add(pool.submit(() -> committed(account, EventType.REPORT_UPDATED, ResourceType.REPORT,
                        UUID.randomUUID(), null, null)));
            }
            for (Future<?> write : writes) {
                write.get();
            }
        } finally {
            pool.shutdownNow();
        }

        List<Long> sequences = jdbc.sql("SELECT sequence FROM realtime.user_feed WHERE account_id = :a ORDER BY 1")
                .param("a", account).query(Long.class).list();
        assertThat(sequences).hasSize(50).first().isEqualTo(1L);
        assertThat(sequences.getLast()).isEqualTo(50L);
    }

    private void committed(UUID account, EventType type, ResourceType resourceType, UUID id, UUID parent,
            Integer version) {
        transactions.executeWithoutResult(status -> feed.publish(account, type, resourceType, id, parent, version));
    }

    private void publishMany(UUID account, int count) {
        for (int i = 0; i < count; i++) {
            committed(account, EventType.REPORT_UPDATED, ResourceType.REPORT, UUID.randomUUID(), null, null);
        }
    }

    private SseClient open(Api.Tokens tokens, String lastEventId) throws Exception {
        SseClient client = SseClient.open(http, baseUrl, tokens.accessToken(), lastEventId);
        clients.add(client);
        return client;
    }

    private HttpResponse<String> sync(Api.Tokens tokens, String query) throws Exception {
        return http.send(HttpRequest.newBuilder(URI.create(baseUrl + "/v1/sync?" + query))
                .header("Authorization", "Bearer " + tokens.accessToken())
                .header("X-App-Platform", "WEB").header("X-App-Version", "1.0.0")
                .GET().build(), HttpResponse.BodyHandlers.ofString());
    }

    private Api.Tokens signIn() throws Exception {
        return signIn(Api.newEmail());
    }

    private Api.Tokens signIn(String email) throws Exception {
        HttpResponse<String> response = http.send(HttpRequest.newBuilder(URI.create(baseUrl + "/v1/auth/sign-ins"))
                .header("Content-Type", "application/json")
                .header("X-App-Platform", "WEB").header("X-App-Version", "1.0.0")
                .POST(HttpRequest.BodyPublishers.ofString(Api.signInBody(email, UUID.randomUUID()))).build(),
                HttpResponse.BodyHandlers.ofString());
        assertThat(response.statusCode()).isEqualTo(200);
        return Api.Tokens.of(response.body());
    }

    private static List<String> ids(List<SseClient.Frame> frames) {
        return frames.stream().map(SseClient.Frame::id).toList();
    }
}
