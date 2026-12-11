package app.bughunt.platform;

import java.sql.Timestamp;
import java.time.Clock;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/**
 * Queues work for the worker in the business transaction (ADR 0003): the job commits with the change or vanishes with
 * it, and nothing slow or remote ever runs inside the transaction. {@code pg_notify} wakes the worker on commit.
 */
@Service
public class Outbox {

    static final String CHANNEL = "outbox";

    private final JdbcClient jdbc;
    private final Ids ids;
    private final Clock clock;

    Outbox(JdbcClient jdbc, Ids ids, Clock clock) {
        this.jdbc = jdbc;
        this.ids = ids;
        this.clock = clock;
    }

    /**
     * @param kind    {@code GENERATE_REPLY} or {@code JUDGE_DIAGNOSIS}
     * @param jobKey  unique key of this work: a second job with the same key is a bug and fails the transaction
     * @param payload JSON object with ids only, never learner text or misconception content
     */
    public void enqueue(String kind, String jobKey, String payload) {
        if (!TransactionSynchronizationManager.isActualTransactionActive()) {
            throw new IllegalStateException("Outbox.enqueue must run inside the business transaction");
        }
        Timestamp now = Timestamp.from(clock.instant());
        jdbc.sql("""
                        INSERT INTO platform.outbox
                            (id, kind, job_key, payload, status, next_attempt_at, created_at, updated_at)
                        VALUES (:id, :kind, :key, :payload::jsonb, 'PENDING', :now, :now, :now)
                        """)
                .param("id", ids.next())
                .param("kind", kind)
                .param("key", jobKey)
                .param("payload", payload)
                .param("now", now)
                .update();
        jdbc.sql("SELECT pg_notify('" + CHANNEL + "', '')").query(String.class).single();
    }
}
