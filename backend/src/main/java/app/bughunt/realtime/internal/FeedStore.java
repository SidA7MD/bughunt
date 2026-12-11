package app.bughunt.realtime.internal;

import app.bughunt.identity.AccountDeleted;
import app.bughunt.realtime.EventType;
import app.bughunt.realtime.Feed;
import app.bughunt.realtime.ResourceType;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.springframework.context.event.EventListener;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/**
 * The per-account feed in {@code realtime.user_feed} (docs/06-realtime.md section 4).
 *
 * <p>The counter row is locked by the writing transaction, so each account's sequences grow in commit order with no
 * gap. {@code pg_notify} inside the same transaction is delivered by PostgreSQL only on commit.
 */
@Repository
class FeedStore implements Feed {

    static final String CHANNEL = "user_feed";
    static final Duration RETENTION = Duration.ofDays(30);
    private static final Map<String, EventType> BY_WIRE =
            Arrays.stream(EventType.values()).collect(Collectors.toMap(EventType::wire, Function.identity()));

    private final JdbcClient jdbc;
    private final Clock clock;

    FeedStore(JdbcClient jdbc, Clock clock) {
        this.jdbc = jdbc;
        this.clock = clock;
    }

    @Override
    public long publish(UUID accountId, EventType type, ResourceType resourceType, UUID resourceId, UUID parentId,
            Integer resourceVersion) {
        if (!TransactionSynchronizationManager.isActualTransactionActive()) {
            throw new IllegalStateException("Feed.publish must run inside the business transaction");
        }
        long sequence = jdbc.sql("""
                        INSERT INTO realtime.feed_counters (account_id, last_sequence) VALUES (:account, 1)
                        ON CONFLICT (account_id) DO UPDATE SET last_sequence = feed_counters.last_sequence + 1
                        RETURNING last_sequence
                        """)
                .param("account", accountId)
                .query(Long.class)
                .single();
        jdbc.sql("""
                        INSERT INTO realtime.user_feed
                            (account_id, sequence, type, resource_type, resource_id, parent_id, resource_version,
                             occurred_at)
                        VALUES (:account, :sequence, :type, :resourceType, :resourceId, :parentId, :version, :now)
                        """)
                .param("account", accountId)
                .param("sequence", sequence)
                .param("type", type.wire())
                .param("resourceType", resourceType.name())
                .param("resourceId", resourceId)
                .param("parentId", parentId)
                .param("version", resourceVersion)
                .param("now", Timestamp.from(clock.instant()))
                .update();
        jdbc.sql("SELECT pg_notify('" + CHANNEL + "', :account)").param("account", accountId.toString())
                .query(String.class).single();
        return sequence;
    }

    /** Events after {@code since}, oldest first. */
    List<Signal> after(UUID accountId, long since, int limit) {
        return jdbc.sql("""
                        SELECT sequence, type, resource_type, resource_id, parent_id, resource_version, occurred_at
                        FROM realtime.user_feed
                        WHERE account_id = :account AND sequence > :since
                        ORDER BY sequence
                        LIMIT :limit
                        """)
                .param("account", accountId)
                .param("since", since)
                .param("limit", limit)
                .query(FeedStore::signal)
                .list();
    }

    long lastSequence(UUID accountId) {
        return jdbc.sql("SELECT last_sequence FROM realtime.feed_counters WHERE account_id = :account")
                .param("account", accountId)
                .query(Long.class)
                .optional()
                .orElse(0L);
    }

    /** Highest sequence removed by retention: a sync from before it must resynchronise. */
    long purgedThrough(UUID accountId) {
        return jdbc.sql("SELECT purged_through FROM realtime.feed_counters WHERE account_id = :account")
                .param("account", accountId)
                .query(Long.class)
                .optional()
                .orElse(0L);
    }

    @Scheduled(cron = "0 17 3 * * *", zone = "UTC")
    void purgeDaily() {
        purge();
    }

    /** 30-day retention, in one statement that also records how far each account was purged. */
    int purge() {
        return jdbc.sql("""
                        WITH purged AS (
                            DELETE FROM realtime.user_feed WHERE occurred_at < :before RETURNING account_id, sequence
                        )
                        UPDATE realtime.feed_counters c
                        SET purged_through = GREATEST(c.purged_through, p.last)
                        FROM (SELECT account_id, max(sequence) AS last FROM purged GROUP BY account_id) p
                        WHERE c.account_id = p.account_id
                        """)
                .param("before", Timestamp.from(clock.instant().minus(RETENTION)))
                .update();
    }

    /** BR-16: in the deletion transaction. */
    @EventListener
    void on(AccountDeleted deleted) {
        jdbc.sql("DELETE FROM realtime.user_feed WHERE account_id = :account").param("account", deleted.accountId())
                .update();
        jdbc.sql("DELETE FROM realtime.feed_counters WHERE account_id = :account")
                .param("account", deleted.accountId()).update();
    }

    private static Signal signal(ResultSet rs, int row) throws SQLException {
        Object version = rs.getObject("resource_version");
        return new Signal(
                rs.getLong("sequence"),
                BY_WIRE.get(rs.getString("type")).wire(),
                rs.getString("resource_type"),
                rs.getObject("resource_id", UUID.class),
                rs.getObject("parent_id", UUID.class),
                version == null ? null : ((Number) version).intValue(),
                Views.time(rs.getTimestamp("occurred_at").toInstant()));
    }

    /** {@code RealtimeEvent} of the contract: ids and versions only, never content. */
    record Signal(long sequence, String type, String resourceType, UUID resourceId, UUID parentId,
            Integer resourceVersion, String occurredAt) {
    }
}
