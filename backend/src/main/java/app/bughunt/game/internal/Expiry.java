package app.bughunt.game.internal;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Inactivity expiry (S-04, system design section 6.5): checked before every hunt action, in its own transaction so the
 * resolution commits even when the action is then refused, and by a task every minute for forgotten hunts. The task
 * holds a transaction-level advisory lock, so one instance runs it at a time.
 */
@Component
class Expiry {

    private static final long TASK_LOCK = 0x4255475f45585049L;
    private static final int BATCH = 100;

    private final JdbcClient jdbc;
    private final Hunts hunts;
    private final Resolution resolution;
    private final TransactionTemplate transactions;
    private final Clock clock;

    Expiry(JdbcClient jdbc, Hunts hunts, Resolution resolution, PlatformTransactionManager transactionManager,
            Clock clock) {
        this.jdbc = jdbc;
        this.hunts = hunts;
        this.resolution = resolution;
        this.transactions = new TransactionTemplate(transactionManager);
        this.clock = clock;
    }

    /** Resolves the hunt as EXPIRED if its deadline passed. Must run outside a transaction. */
    void resolveIfExpired(UUID huntId) {
        transactions.executeWithoutResult(status -> hunts.lock(huntId).ifPresent(this::expireIfDue));
    }

    @Scheduled(fixedDelayString = "PT1M", initialDelayString = "PT1M")
    void expireForgottenHunts() {
        transactions.executeWithoutResult(status -> {
            Boolean locked = jdbc.sql("SELECT pg_try_advisory_xact_lock(:key)").param("key", TASK_LOCK)
                    .query(Boolean.class).single();
            if (!Boolean.TRUE.equals(locked)) {
                return;
            }
            List<UUID> due = jdbc.sql("""
                            SELECT id FROM game.hunts
                            WHERE status IN ('ACTIVE', 'CORRECTING') AND expires_at <= :now
                            ORDER BY expires_at
                            LIMIT :batch
                            FOR UPDATE SKIP LOCKED
                            """)
                    .param("now", Timestamp.from(clock.instant()))
                    .param("batch", BATCH)
                    .query(UUID.class)
                    .list();
            for (UUID id : due) {
                hunts.lock(id).ifPresent(this::expireIfDue);
            }
        });
    }

    private void expireIfDue(Hunts.Hunt hunt) {
        Instant now = clock.instant();
        if (!hunt.resolved() && !hunt.expiresAt().isAfter(now)) {
            resolution.resolve(hunt, "EXPIRED", Resolution.budgetOutcome(hunt.status()), hunt.turnCount(), now);
        }
    }
}
