package app.bughunt.game;

import static org.assertj.core.api.Assertions.assertThat;

import app.bughunt.support.Api;
import app.bughunt.support.Hunting;
import app.bughunt.support.IntegrationTest;
import app.bughunt.support.ScriptedLlm;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import tools.jackson.databind.JsonNode;

/** docs/04-idempotency-and-concurrency.md section 3.5, and the phase 3 exit criterion on 20 concurrent turns. */
@IntegrationTest
class HuntConcurrencyTest {

    @Autowired
    private MockMvc mvc;

    @Autowired
    private ScriptedLlm llm;

    @Autowired
    private JdbcClient jdbc;

    private Hunting learner;

    @BeforeEach
    void setUp() throws Exception {
        llm.reset();
        learner = new Hunting(mvc, new Api(mvc).signIn().accessToken());
    }

    @Test
    void twenty_concurrent_turns_on_one_hunt_accept_exactly_one() throws Exception {
        JsonNode hunt = learner.newHunt();
        String id = hunt.get("id").asString();
        long version = hunt.get("version").asLong();
        llm.hold();
        List<MvcResult> results;
        try {
            results = together(20, i -> () -> learner.turn(id, version, "Question number " + i));
        } finally {
            llm.open();
        }

        Map<String, Long> outcomes = results.stream().collect(Collectors.groupingBy(HuntConcurrencyTest::outcome,
                Collectors.counting()));
        assertThat(outcomes).containsExactlyInAnyOrderEntriesOf(Map.of("202", 1L, "HUNT_BUSY", 19L));
        assertThat(count("SELECT count(*) FROM game.turns WHERE hunt_id = :id::uuid", id)).isEqualTo(1);
        assertThat(count("""
                SELECT count(*) FROM platform.outbox o JOIN game.turns t ON o.job_key = 'turn:' || t.id
                WHERE t.hunt_id = :id::uuid
                """, id)).isEqualTo(1);
    }

    @Test
    void two_diagnoses_at_once_on_the_last_attempt_resolve_the_hunt_once() throws Exception {
        String id = learner.newHunt().get("id").asString();
        llm.verdict("MISS", "UNRELATED");
        learner.playDiagnosis(id, "The student is wrong about numbers");
        learner.playDiagnosis(id, "The student is wrong about strings");
        long version = learner.hunt(id).get("version").asLong();

        List<MvcResult> results = together(2, i -> () -> learner.diagnosis(id, version, "Last guess number " + i));

        assertThat(results.stream().map(HuntConcurrencyTest::outcome).toList())
                .containsExactlyInAnyOrder("202", "HUNT_BUSY");
        String accepted = results.stream().filter(r -> r.getResponse().getStatus() == 202).findFirst().orElseThrow()
                .getResponse().getHeader("Location");
        learner.awaitDone(accepted);
        JsonNode hunt = learner.hunt(id);
        assertThat(hunt.get("status").asString()).isEqualTo("REVEALED");
        assertThat(hunt.get("diagnosisAttemptsUsed").asInt()).isEqualTo(3);
        assertThat(count("""
                SELECT count(*) FROM realtime.user_feed f JOIN game.hunts h ON h.learner_id = f.account_id
                WHERE h.id = :id::uuid AND f.type = 'hunt.resolved' AND f.resource_id = h.id
                """, id)).isEqualTo(1);
    }

    private static List<MvcResult> together(int count, Function<Integer, Callable<MvcResult>> task)
            throws Exception {
        CountDownLatch start = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(count);
        try {
            List<Future<MvcResult>> futures = new ArrayList<>();
            for (int i = 0; i < count; i++) {
                Callable<MvcResult> call = task.apply(i);
                futures.add(pool.submit(() -> {
                    start.await();
                    return call.call();
                }));
            }
            start.countDown();
            List<MvcResult> results = new ArrayList<>();
            for (Future<MvcResult> future : futures) {
                results.add(future.get());
            }
            return results;
        } finally {
            pool.shutdownNow();
        }
    }

    private static String outcome(MvcResult result) {
        try {
            int status = result.getResponse().getStatus();
            return status == 202 ? "202" : Api.json(result.getResponse().getContentAsString()).get("code").asString();
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private int count(String sql, String huntId) {
        return jdbc.sql(sql).param("id", huntId).query(Integer.class).single();
    }
}
