package app.bughunt.platform;

import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Semaphore;
import java.util.function.Function;
import java.util.stream.Collectors;
import javax.sql.DataSource;
import org.postgresql.PGConnection;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.SmartLifecycle;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * The worker role (system design section 5.1): takes outbox jobs with {@code FOR UPDATE SKIP LOCKED}, woken by
 * {@code NOTIFY outbox} with a one-second poll as fallback, and runs each on a virtual thread.
 *
 * <p>Taking a job commits at once and sets a lease, so no transaction stays open while a handler waits for the AI
 * provider. A job whose worker died is taken again when its lease ends; its handler must check the state it expects
 * before writing (docs/04-idempotency-and-concurrency.md section 3.4).
 */
@Component
class OutboxWorker implements SmartLifecycle {

    private static final Logger log = LoggerFactory.getLogger(OutboxWorker.class);
    private static final int WAIT_MILLIS = 1000;
    private static final Duration RETENTION = Duration.ofDays(7);

    private final DataSource dataSource;
    private final JdbcClient jdbc;
    private final Clock clock;
    private final Map<String, OutboxJobHandler> handlers;
    private final boolean enabled;
    private final int maxAttempts;
    private final Duration lease;
    private final Duration retryDelay;
    private final Semaphore slots;
    private volatile boolean running;
    private Thread thread;

    OutboxWorker(DataSource dataSource, JdbcClient jdbc, Clock clock, List<OutboxJobHandler> handlers,
            @Value("${bughunt.worker.enabled}") boolean enabled,
            @Value("${bughunt.worker.max-attempts}") int maxAttempts,
            @Value("${bughunt.worker.lease}") Duration lease,
            @Value("${bughunt.worker.retry-delay}") Duration retryDelay,
            @Value("${bughunt.worker.concurrency}") int concurrency) {
        this.dataSource = dataSource;
        this.jdbc = jdbc;
        this.clock = clock;
        this.handlers = handlers.stream().collect(Collectors.toMap(OutboxJobHandler::kind, Function.identity()));
        this.enabled = enabled;
        this.maxAttempts = maxAttempts;
        this.lease = lease;
        this.retryDelay = retryDelay;
        this.slots = new Semaphore(concurrency);
    }

    @Override
    public void start() {
        running = true;
        if (enabled) {
            thread = Thread.ofVirtual().name("outbox-worker").start(this::listen);
        }
    }

    @Override
    public void stop() {
        running = false;
        if (thread != null) {
            thread.interrupt();
        }
    }

    @Override
    public boolean isRunning() {
        return running;
    }

    /** After the web server: no job runs before the application is ready. */
    @Override
    public int getPhase() {
        return SmartLifecycle.DEFAULT_PHASE;
    }

    private void listen() {
        while (running) {
            try (Connection connection = dataSource.getConnection()) {
                connection.setAutoCommit(true);
                try (Statement statement = connection.createStatement()) {
                    statement.execute("LISTEN " + Outbox.CHANNEL);
                }
                PGConnection pg = connection.unwrap(PGConnection.class);
                while (running) {
                    drain();
                    // Woken by a notification, or after one second: jobs whose retry time came need no notification.
                    pg.getNotifications(WAIT_MILLIS);
                }
            } catch (SQLException | RuntimeException e) {
                if (running) {
                    log.warn("Outbox worker lost its connection; listening again in one second ({})",
                            e.getClass().getSimpleName());
                    pause();
                }
            }
        }
    }

    /** Takes as many ready jobs as there are free slots and starts each on its own virtual thread. */
    void drain() {
        int free = slots.availablePermits();
        if (free == 0) {
            return;
        }
        for (OutboxJobHandler.Job job : take(free)) {
            slots.acquireUninterruptibly();
            Thread.ofVirtual().name("outbox-job").start(() -> {
                try {
                    run(job);
                } finally {
                    slots.release();
                }
            });
        }
    }

    private List<OutboxJobHandler.Job> take(int limit) {
        Timestamp now = Timestamp.from(clock.instant());
        return jdbc.sql("""
                        UPDATE platform.outbox o
                        SET attempts = o.attempts + 1, locked_until = :leaseEnd, updated_at = :now
                        WHERE o.id IN (
                            SELECT id FROM platform.outbox
                            WHERE status = 'PENDING' AND next_attempt_at <= :now
                              AND (locked_until IS NULL OR locked_until <= :now)
                            ORDER BY next_attempt_at
                            LIMIT :limit
                            FOR UPDATE SKIP LOCKED)
                        RETURNING o.id, o.kind, o.job_key, o.payload::text AS payload, o.attempts
                        """)
                .param("leaseEnd", Timestamp.from(clock.instant().plus(lease)))
                .param("now", now)
                .param("limit", limit)
                .query((rs, row) -> new OutboxJobHandler.Job(
                        rs.getObject("id", java.util.UUID.class),
                        rs.getString("kind"),
                        rs.getString("job_key"),
                        rs.getString("payload"),
                        rs.getInt("attempts")))
                .list();
    }

    private void run(OutboxJobHandler.Job job) {
        OutboxJobHandler handler = handlers.get(job.kind());
        if (handler == null) {
            log.error("No handler for outbox job kind {}", job.kind());
            finish(job, "FAILED");
            return;
        }
        try {
            handler.handle(job);
            finish(job, "DONE");
        } catch (RuntimeException e) {
            if (job.attempt() >= maxAttempts) {
                log.warn("Outbox job {} failed on its last attempt ({})", job.key(), e.getClass().getSimpleName());
                try {
                    handler.exhausted(job);
                } finally {
                    finish(job, "FAILED");
                }
            } else {
                log.info("Outbox job {} failed on attempt {}, retried later ({})", job.key(), job.attempt(),
                        e.getClass().getSimpleName());
                retryLater(job);
            }
        }
    }

    private void finish(OutboxJobHandler.Job job, String status) {
        jdbc.sql("UPDATE platform.outbox SET status = :status, locked_until = NULL, updated_at = :now WHERE id = :id")
                .param("status", status)
                .param("now", Timestamp.from(clock.instant()))
                .param("id", job.id())
                .update();
    }

    private void retryLater(OutboxJobHandler.Job job) {
        jdbc.sql("""
                        UPDATE platform.outbox
                        SET locked_until = NULL, next_attempt_at = :next, updated_at = :now
                        WHERE id = :id
                        """)
                .param("next", Timestamp.from(clock.instant().plus(retryDelay.multipliedBy(job.attempt()))))
                .param("now", Timestamp.from(clock.instant()))
                .param("id", job.id())
                .update();
    }

    /** Finished jobs are kept a week for investigation, then removed. */
    @Scheduled(cron = "0 41 3 * * *", zone = "UTC")
    void purge() {
        jdbc.sql("DELETE FROM platform.outbox WHERE status <> 'PENDING' AND updated_at < :before")
                .param("before", Timestamp.from(clock.instant().minus(RETENTION)))
                .update();
    }

    private void pause() {
        try {
            Thread.sleep(1000);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
