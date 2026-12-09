package app.bughunt.platform;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import app.bughunt.support.IntegrationTest;
import app.bughunt.support.MutableClock;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/** docs/04-idempotency-and-concurrency.md sections 1.3 and 3.5, on a real PostgreSQL. */
@IntegrationTest
@Import(MutableClock.Config.class)
class IdempotencyTest {

    private static final UUID ACCOUNT = UUID.fromString("0194b1c2-0a11-7a01-8a01-000000000001");
    private static final UUID OTHER_ACCOUNT = UUID.fromString("0194b1c2-0a11-7a01-8a01-000000000002");
    private static final byte[] BODY = hash("POST", "/v1/hunts/1/turns", "{\"huntVersion\":9,\"message\":\"Hi\"}");
    private static final byte[] OTHER_BODY = hash("POST", "/v1/hunts/1/turns", "{\"huntVersion\":9,\"message\":\"Yo\"}");

    @Autowired
    private Idempotency idempotency;

    @Autowired
    private JdbcClient jdbc;

    @Autowired
    private MutableClock clock;

    @Autowired
    private PlatformTransactionManager transactionManager;

    private final AtomicInteger runs = new AtomicInteger();

    @BeforeEach
    void create_effect_table() {
        jdbc.sql("CREATE TABLE IF NOT EXISTS public.idempotency_effects (key uuid NOT NULL)").update();
    }

    @AfterEach
    void clean() {
        jdbc.sql("DELETE FROM public.idempotency_effects").update();
        jdbc.sql("DELETE FROM platform.idempotency_keys").update();
    }

    @Test
    void replays_the_stored_response_without_running_the_action_again() {
        UUID key = UUID.randomUUID();
        StoredResponse first = idempotency.execute(ACCOUNT, key, BODY, () -> accepted(key));

        List<StoredResponse> replays = new ArrayList<>();
        for (int i = 0; i < 10; i++) {
            replays.add(idempotency.execute(ACCOUNT, key, BODY, () -> accepted(key)));
        }

        assertThat(first.replayed()).isFalse();
        assertThat(replays).allSatisfy(replay -> {
            assertThat(replay.replayed()).isTrue();
            assertThat(replay.status()).isEqualTo(first.status());
            assertThat(replay.location()).isEqualTo(first.location());
            assertThat(replay.body()).isEqualTo(first.body());
        });
        assertThat(runs).hasValue(1);
        assertThat(effects()).isEqualTo(1);
    }

    @Test
    void refuses_the_same_key_with_another_body() {
        UUID key = UUID.randomUUID();
        idempotency.execute(ACCOUNT, key, BODY, () -> accepted(key));

        assertThatThrownBy(() -> idempotency.execute(ACCOUNT, key, OTHER_BODY, () -> accepted(key)))
                .isInstanceOfSatisfying(ApiException.class,
                        e -> assertThat(e.code()).isEqualTo(ErrorCode.IDEMPOTENCY_KEY_REUSED));
        assertThat(runs).hasValue(1);
    }

    @Test
    void scopes_keys_by_account() {
        UUID key = UUID.randomUUID();
        idempotency.execute(ACCOUNT, key, BODY, () -> accepted(key));

        StoredResponse other = idempotency.execute(OTHER_ACCOUNT, key, OTHER_BODY, () -> accepted(key));

        assertThat(other.replayed()).isFalse();
        assertThat(runs).hasValue(2);
    }

    @Test
    void answers_in_progress_while_the_first_request_runs() throws Exception {
        UUID key = UUID.randomUUID();
        CountDownLatch started = new CountDownLatch(1);
        CountDownLatch finish = new CountDownLatch(1);
        ExecutorService executor = Executors.newSingleThreadExecutor();
        try {
            Future<StoredResponse> first = executor.submit(() -> idempotency.execute(ACCOUNT, key, BODY, () -> {
                started.countDown();
                await(finish);
                return accepted(key);
            }));
            assertThat(started.await(10, TimeUnit.SECONDS)).isTrue();

            assertThatThrownBy(() -> idempotency.execute(ACCOUNT, key, BODY, () -> accepted(key)))
                    .isInstanceOfSatisfying(ApiException.class, e -> {
                        assertThat(e.code()).isEqualTo(ErrorCode.IDEMPOTENCY_REQUEST_IN_PROGRESS);
                        assertThat(e.retryAfterSeconds()).isEqualTo(1);
                    });

            finish.countDown();
            assertThat(first.get(10, TimeUnit.SECONDS).replayed()).isFalse();
        } finally {
            executor.shutdownNow();
        }
        assertThat(runs).hasValue(1);
    }

    @Test
    void runs_the_action_once_for_twenty_concurrent_requests_with_the_same_key() throws Exception {
        UUID key = UUID.randomUUID();
        CountDownLatch go = new CountDownLatch(1);
        ExecutorService executor = Executors.newFixedThreadPool(20);
        List<Future<String>> outcomes = new ArrayList<>();
        try {
            for (int i = 0; i < 20; i++) {
                outcomes.add(executor.submit(() -> {
                    await(go);
                    try {
                        StoredResponse response = idempotency.execute(ACCOUNT, key, BODY, () -> accepted(key));
                        return response.replayed() ? "REPLAYED" : "RAN";
                    } catch (ApiException e) {
                        return e.code().name();
                    }
                }));
            }
            go.countDown();
            List<String> results = new ArrayList<>();
            for (Future<String> outcome : outcomes) {
                results.add(outcome.get(30, TimeUnit.SECONDS));
            }

            assertThat(results).filteredOn("RAN"::equals).hasSize(1);
            assertThat(results).allMatch(r -> List.of("RAN", "REPLAYED", "IDEMPOTENCY_REQUEST_IN_PROGRESS").contains(r));
        } finally {
            executor.shutdownNow();
        }
        assertThat(runs).hasValue(1);
        assertThat(effects()).isEqualTo(1);
    }

    @Test
    void stores_a_business_refusal_rolls_back_its_effects_and_replays_it() {
        UUID key = UUID.randomUUID();
        assertThatThrownBy(() -> idempotency.execute(ACCOUNT, key, BODY, () -> {
            accepted(key);
            throw ApiException.withRetryAfter(ErrorCode.DAILY_TURN_QUOTA_REACHED, 3600);
        })).isInstanceOf(ApiException.class);

        assertThatThrownBy(() -> idempotency.execute(ACCOUNT, key, BODY, () -> accepted(key)))
                .isInstanceOfSatisfying(ApiException.class, e -> {
                    assertThat(e.code()).isEqualTo(ErrorCode.DAILY_TURN_QUOTA_REACHED);
                    assertThat(e.retryAfterSeconds()).isEqualTo(3600);
                });
        assertThat(runs).hasValue(1);
        assertThat(effects()).isZero();
    }

    @Test
    void replays_the_field_errors_of_a_stored_refusal() {
        UUID key = UUID.randomUUID();
        List<FieldViolation> errors = List.of(new FieldViolation("turnLimit", FieldErrorCode.OUT_OF_RANGE));
        assertThatThrownBy(() -> idempotency.execute(ACCOUNT, key, BODY, () -> {
            throw ApiException.withErrors(ErrorCode.SETTING_VALUE_INVALID, errors);
        })).isInstanceOf(ApiException.class);

        assertThatThrownBy(() -> idempotency.execute(ACCOUNT, key, BODY, () -> accepted(key)))
                .isInstanceOfSatisfying(ApiException.class, e -> assertThat(e.errors()).isEqualTo(errors));
    }

    @Test
    void releases_the_key_after_an_unexpected_failure_so_a_retry_runs_again() {
        UUID key = UUID.randomUUID();
        assertThatThrownBy(() -> idempotency.execute(ACCOUNT, key, BODY, () -> {
            accepted(key);
            throw new IllegalStateException("provider down");
        })).isInstanceOf(IllegalStateException.class);
        assertThat(effects()).isZero();

        StoredResponse retry = idempotency.execute(ACCOUNT, key, BODY, () -> accepted(key));

        assertThat(retry.replayed()).isFalse();
        assertThat(runs).hasValue(2);
        assertThat(effects()).isEqualTo(1);
    }

    @Test
    void claims_a_key_left_in_progress_for_sixty_seconds() {
        UUID key = UUID.randomUUID();
        leaveInProgress(key, BODY);

        assertThatThrownBy(() -> idempotency.execute(ACCOUNT, key, BODY, () -> accepted(key)))
                .isInstanceOfSatisfying(ApiException.class,
                        e -> assertThat(e.code()).isEqualTo(ErrorCode.IDEMPOTENCY_REQUEST_IN_PROGRESS));

        clock.advance(Duration.ofSeconds(61));
        StoredResponse taken = idempotency.execute(ACCOUNT, key, BODY, () -> accepted(key));

        assertThat(taken.replayed()).isFalse();
        assertThat(runs).hasValue(1);
    }

    @Test
    void a_stale_owner_cannot_complete_once_its_key_was_claimed_again() throws Exception {
        UUID key = UUID.randomUUID();
        CountDownLatch started = new CountDownLatch(1);
        CountDownLatch finish = new CountDownLatch(1);
        ExecutorService executor = Executors.newSingleThreadExecutor();
        try {
            Future<StoredResponse> stale = executor.submit(() -> idempotency.execute(ACCOUNT, key, BODY, () -> {
                StoredResponse response = accepted(key);
                started.countDown();
                await(finish);
                return response;
            }));
            assertThat(started.await(10, TimeUnit.SECONDS)).isTrue();
            clock.advance(Duration.ofSeconds(61));
            idempotency.execute(ACCOUNT, key, BODY, () -> accepted(key));

            finish.countDown();

            assertThatThrownBy(() -> stale.get(10, TimeUnit.SECONDS))
                    .hasCauseInstanceOf(ApiException.class)
                    .cause()
                    .satisfies(e -> assertThat(((ApiException) e).code())
                            .isEqualTo(ErrorCode.IDEMPOTENCY_REQUEST_IN_PROGRESS));
        } finally {
            executor.shutdownNow();
        }
        assertThat(effects()).isEqualTo(1);
        assertThat(idempotency.execute(ACCOUNT, key, BODY, () -> accepted(key)).replayed()).isTrue();
    }

    @Test
    void treats_a_key_as_new_after_twenty_four_hours_and_purges_it() {
        UUID key = UUID.randomUUID();
        idempotency.execute(ACCOUNT, key, BODY, () -> accepted(key));
        clock.advance(Duration.ofHours(24));

        assertThat(idempotency.execute(ACCOUNT, key, OTHER_BODY, () -> accepted(key)).replayed()).isFalse();

        clock.advance(Duration.ofHours(24));
        idempotency.purgeExpired();
        assertThat(jdbc.sql("SELECT count(*) FROM platform.idempotency_keys").query(Integer.class).single()).isZero();
    }

    @Test
    void refuses_to_run_inside_a_transaction() {
        UUID key = UUID.randomUUID();
        TransactionTemplate transaction = new TransactionTemplate(transactionManager);

        assertThatThrownBy(() -> transaction.executeWithoutResult(
                status -> idempotency.execute(ACCOUNT, key, BODY, () -> accepted(key))))
                .isInstanceOf(IllegalStateException.class);
    }

    private StoredResponse accepted(UUID key) {
        runs.incrementAndGet();
        jdbc.sql("INSERT INTO public.idempotency_effects (key) VALUES (:key)").param("key", key).update();
        return StoredResponse.of(202, "/v1/hunts/1/turns/" + key, "{\"id\":\"" + key + "\",\"status\":\"PENDING\"}");
    }

    private void leaveInProgress(UUID key, byte[] hash) {
        jdbc.sql("""
                        INSERT INTO platform.idempotency_keys
                            (account_id, key, request_hash, state, created_at, updated_at, expires_at)
                        VALUES (:account, :key, :hash, 'IN_PROGRESS', :now, :now, :expires)
                        """)
                .param("account", ACCOUNT)
                .param("key", key)
                .param("hash", hash)
                .param("now", java.sql.Timestamp.from(clock.instant()))
                .param("expires", java.sql.Timestamp.from(clock.instant().plus(Duration.ofHours(24))))
                .update();
    }

    private int effects() {
        return jdbc.sql("SELECT count(*) FROM public.idempotency_effects").query(Integer.class).single();
    }

    private static byte[] hash(String method, String path, String body) {
        return Idempotency.fingerprint(method, path, body.getBytes(StandardCharsets.UTF_8));
    }

    private static void await(CountDownLatch latch) {
        try {
            if (!latch.await(10, TimeUnit.SECONDS)) {
                throw new IllegalStateException("Timed out waiting for the test");
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
    }
}
