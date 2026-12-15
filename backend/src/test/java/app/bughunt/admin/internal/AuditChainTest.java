package app.bughunt.admin.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

import app.bughunt.admin.AuditLog;
import app.bughunt.identity.AccessIdentity;
import app.bughunt.support.Api;
import app.bughunt.support.ContractSchemas;
import app.bughunt.support.IntegrationTest;
import app.bughunt.support.TestKeys;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;
import tools.jackson.databind.JsonNode;

/** The audit chain (docs/modules/admin.md sections 3 and 4). */
@IntegrationTest
class AuditChainTest {

    private static final AccessIdentity IDENTITY = new AccessIdentity("admin@example.org");

    @Autowired
    private Audit audit;

    @Autowired
    private JdbcClient jdbc;

    @Autowired
    private MockMvc mvc;

    @Autowired
    private PlatformTransactionManager transactionManager;

    private TransactionTemplate transactions;

    @BeforeEach
    void setUp() {
        transactions = new TransactionTemplate(transactionManager);
        inRequest();
    }

    @AfterEach
    void tearDown() {
        RequestContextHolder.resetRequestAttributes();
    }

    @Test
    void chains_each_entry_to_the_previous_one() {
        Audit.Entry first = transactions.execute(status -> record("First."));
        Audit.Entry second = transactions.execute(status -> record("Second."));

        assertThat(second.sequence()).isEqualTo(first.sequence() + 1);
        assertThat(second.previousHash()).isEqualTo(first.hash());
        assertThat(second.hash()).isEqualTo(Audit.hash(second)).isNotEqualTo(first.hash());
        assertThat(second.traceId()).matches("^[0-9a-f]{32}$");
        assertThat(audit.firstBreak()).isEmpty();
    }

    @Test
    void twenty_parallel_writers_keep_the_chain_intact() throws Exception {
        long before = count();
        ExecutorService pool = Executors.newFixedThreadPool(20);
        CountDownLatch start = new CountDownLatch(1);
        try {
            List<Future<Audit.Entry>> futures = new ArrayList<>();
            for (int i = 0; i < 20; i++) {
                int n = i;
                futures.add(pool.submit(() -> {
                    inRequest();
                    start.await();
                    return transactions.execute(status -> record("Parallel " + n + "."));
                }));
            }
            start.countDown();
            for (Future<Audit.Entry> future : futures) {
                future.get(30, TimeUnit.SECONDS);
            }
        } finally {
            pool.shutdownNow();
        }

        assertThat(count()).isEqualTo(before + 20);
        assertThat(jdbc.sql("SELECT max(sequence) FROM admin.audit_events").query(Long.class).single())
                .isEqualTo(count());
        assertThat(audit.firstBreak()).isEmpty();
    }

    @Test
    void an_entry_rolls_back_with_its_change() {
        long before = count();
        assertThatThrownBy(() -> transactions.executeWithoutResult(status -> {
            record("Rolled back.");
            throw new IllegalStateException("Forced failure after the change");
        })).hasMessage("Forced failure after the change");

        assertThat(count()).isEqualTo(before);
        assertThat(audit.firstBreak()).isEmpty();
    }

    @Test
    void is_written_only_inside_a_transaction() {
        assertThatThrownBy(() -> record("No transaction.")).isInstanceOf(IllegalStateException.class);
    }

    @Test
    void the_database_refuses_to_rewrite_an_entry() {
        Audit.Entry entry = transactions.execute(status -> record("Kept."));

        for (String rewrite : List.of(
                "UPDATE admin.audit_events SET reason = 'Rewritten.' WHERE id = '" + entry.id() + "'",
                "DELETE FROM admin.audit_events WHERE id = '" + entry.id() + "'",
                "TRUNCATE admin.audit_events")) {
            assertThatThrownBy(() -> jdbc.sql(rewrite).update()).as(rewrite)
                    .isInstanceOf(DataAccessException.class)
                    .rootCause().hasMessageContaining("admin.audit_events is append-only");
        }
        assertThat(jdbc.sql("SELECT reason FROM admin.audit_events WHERE id = :id").param("id", entry.id())
                .query(String.class).single()).isEqualTo("Kept.");
    }

    @Test
    void the_verification_finds_a_rewritten_entry() {
        Audit.Entry entry = transactions.execute(status -> record("Original."));
        transactions.executeWithoutResult(status -> {
            // Only the table owner could do this; the transaction is rolled back, trigger included.
            jdbc.sql("ALTER TABLE admin.audit_events DISABLE TRIGGER audit_events_no_update_or_delete").update();
            jdbc.sql("UPDATE admin.audit_events SET reason = 'Rewritten.' WHERE id = :id")
                    .param("id", entry.id()).update();

            assertThat(audit.firstBreak()).hasValue(entry.sequence());
            status.setRollbackOnly();
        });

        assertThat(audit.firstBreak()).isEmpty();
    }

    @Test
    void lists_the_log_newest_first_in_pages() throws Exception {
        transactions.execute(status -> record("Page one."));
        Audit.Entry newest = transactions.execute(status -> record("Page two."));
        Api api = new Api(mvc);
        Api.Tokens admin = api.signIn();
        jdbc.sql("UPDATE identity.accounts SET roles = ARRAY['LEARNER', 'ADMIN'] WHERE id = :id")
                .param("id", admin.accountId()).update();

        MvcResult first = mvc.perform(Api.authorized(get("https://admin.bughunt.app/v1/admin/audit-events?limit=1"),
                admin.accessToken()).header("Cf-Access-Jwt-Assertion", TestKeys.accessToken("admin@example.org")))
                .andReturn();

        assertThat(first.getResponse().getStatus()).isEqualTo(200);
        assertThat(first.getResponse().getHeader("Cache-Control")).isEqualTo("no-store");
        String body = first.getResponse().getContentAsString();
        ContractSchemas.assertMatches("AuditEventPage", body);
        JsonNode page = Api.json(body);
        JsonNode item = page.get("items").get(0);
        assertThat(item.get("sequence").asLong()).isEqualTo(newest.sequence());
        assertThat(item.get("hash").asString()).isEqualTo(newest.hash());
        assertThat(item.get("action").asString()).isEqualTo("SETTINGS_UPDATE");
        assertThat(item.get("targetId").isNull()).isTrue();
        assertThat(item.has("accessIdentity")).isFalse();

        MvcResult second = mvc.perform(Api.authorized(get("https://admin.bughunt.app/v1/admin/audit-events?limit=1"
                        + "&cursor=" + page.get("nextCursor").asString()), admin.accessToken())
                .header("Cf-Access-Jwt-Assertion", TestKeys.accessToken("admin@example.org"))).andReturn();
        assertThat(Api.json(second.getResponse().getContentAsString()).get("items").get(0).get("sequence").asLong())
                .isEqualTo(newest.sequence() - 1);
    }

    private Audit.Entry record(String reason) {
        return audit.append(UUID.randomUUID(), IDENTITY, AuditLog.Action.SETTINGS_UPDATE, null,
                List.of(new AuditLog.Change("turnLimit", "20", "15"), new AuditLog.Change("hintLimit", null, "2")), reason);
    }

    private long count() {
        return jdbc.sql("SELECT count(*) FROM admin.audit_events").query(Long.class).single();
    }

    private static void inRequest() {
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(new MockHttpServletRequest()));
    }
}
