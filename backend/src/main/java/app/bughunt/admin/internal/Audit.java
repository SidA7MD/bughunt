package app.bughunt.admin.internal;

import app.bughunt.identity.AccessIdentity;
import app.bughunt.platform.Ids;
import app.bughunt.platform.TraceIds;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.HexFormat;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

/**
 * The audit log (docs/modules/admin.md section 3). Every administration write calls {@link #record} inside its own
 * transaction, so the change and its entry commit or roll back together. Entries form a chain: each stores the
 * SHA-256 of the previous one, and writers wait for each other on a transaction-level lock so the chain never forks.
 * A nightly task walks the chain and logs an error, which alerts, on the first broken link.
 */
@Component
class Audit {

    private static final Logger log = LoggerFactory.getLogger(Audit.class);
    /** "BUG_AUDI": one writer at a time extends the chain. */
    private static final long CHAIN_LOCK = 0x4255475f41554449L;
    private static final int VERIFY_BATCH = 500;
    private static final TypeReference<List<Change>> CHANGES = new TypeReference<>() {
    };

    private final JdbcClient jdbc;
    private final JsonMapper json;
    private final Ids ids;
    private final Clock clock;

    Audit(JdbcClient jdbc, JsonMapper json, Ids ids, Clock clock) {
        this.jdbc = jdbc;
        this.json = json;
        this.ids = ids;
        this.clock = clock;
    }

    /** Appends the entry of a change. Must run in the change's transaction, during an administration request. */
    Entry record(UUID actorId, AccessIdentity identity, Action action, UUID targetId, List<Change> changes,
            String reason) {
        if (!TransactionSynchronizationManager.isActualTransactionActive()) {
            throw new IllegalStateException("An audit entry is written in the transaction of its change");
        }
        String traceId = TraceIds.current()
                .orElseThrow(() -> new IllegalStateException("An audit entry belongs to an administration request"));
        jdbc.sql("SELECT pg_advisory_xact_lock(:key)").param("key", CHAIN_LOCK).query().singleRow();
        Optional<Link> last = jdbc.sql("SELECT sequence, hash FROM admin.audit_events ORDER BY sequence DESC LIMIT 1")
                .query((rs, row) -> new Link(rs.getLong("sequence"), rs.getString("hash")))
                .optional();
        long sequence = last.map(link -> link.sequence() + 1).orElse(1L);
        String previousHash = last.map(Link::hash).orElse(null);
        Entry unsigned = new Entry(ids.next(), sequence, clock.instant().truncatedTo(ChronoUnit.MICROS), actorId,
                identity.email(), action, targetId, List.copyOf(changes), reason, traceId, previousHash, null);
        Entry entry = unsigned.withHash(hash(unsigned));
        jdbc.sql("""
                        INSERT INTO admin.audit_events (id, sequence, occurred_at, actor_id, access_identity, action,
                            target_type, target_id, changes, reason, trace_id, previous_hash, hash)
                        VALUES (:id, :sequence, :occurredAt, :actorId, :accessIdentity, :action, :targetType,
                            :targetId, :changes::jsonb, :reason, :traceId, :previousHash, :hash)
                        """)
                .param("id", entry.id())
                .param("sequence", entry.sequence())
                .param("occurredAt", Timestamp.from(entry.occurredAt()))
                .param("actorId", entry.actorId())
                .param("accessIdentity", entry.accessIdentity())
                .param("action", entry.action().name())
                .param("targetType", entry.action().target().name())
                .param("targetId", entry.targetId())
                .param("changes", json.writeValueAsString(entry.changes()))
                .param("reason", entry.reason())
                .param("traceId", entry.traceId())
                .param("previousHash", entry.previousHash())
                .param("hash", entry.hash())
                .update();
        return entry;
    }

    /** Newest first, after the given sequence when there is one. */
    List<Entry> page(Long beforeSequence, int limit) {
        return jdbc.sql("""
                        SELECT * FROM admin.audit_events
                        WHERE :before::bigint IS NULL OR sequence < :before::bigint
                        ORDER BY sequence DESC
                        LIMIT :limit
                        """)
                .param("before", beforeSequence)
                .param("limit", limit)
                .query((rs, row) -> entry(rs))
                .list();
    }

    /** The sequence of the first entry whose hash or link does not hold, if any. */
    OptionalLong firstBreak() {
        String previousHash = null;
        long expected = 1;
        while (true) {
            List<Entry> batch = jdbc.sql("""
                            SELECT * FROM admin.audit_events WHERE sequence >= :from ORDER BY sequence LIMIT :batch
                            """)
                    .param("from", expected)
                    .param("batch", VERIFY_BATCH)
                    .query((rs, row) -> entry(rs))
                    .list();
            for (Entry entry : batch) {
                if (entry.sequence() != expected || !Objects.equals(entry.previousHash(), previousHash)
                        || !hash(entry).equals(entry.hash())) {
                    return OptionalLong.of(expected);
                }
                previousHash = entry.hash();
                expected++;
            }
            if (batch.size() < VERIFY_BATCH) {
                return OptionalLong.empty();
            }
        }
    }

    @Scheduled(cron = "0 29 3 * * *", zone = "UTC")
    void verifyNightly() {
        firstBreak().ifPresentOrElse(
                sequence -> log.error("Audit chain broken at sequence {}", sequence),
                () -> log.info("Audit chain verified"));
    }

    /**
     * SHA-256 of every field but the hash, each written with its length so no two entries share a text. The time is
     * kept to the microsecond, as the database stores it.
     */
    static String hash(Entry entry) {
        StringBuilder text = new StringBuilder();
        field(text, Long.toString(entry.sequence()));
        field(text, entry.id().toString());
        field(text, DateTimeFormatter.ISO_INSTANT.format(entry.occurredAt()));
        field(text, entry.actorId().toString());
        field(text, entry.accessIdentity());
        field(text, entry.action().name());
        field(text, entry.action().target().name());
        field(text, entry.targetId() == null ? null : entry.targetId().toString());
        field(text, Integer.toString(entry.changes().size()));
        for (Change change : entry.changes()) {
            field(text, change.field());
            field(text, change.before());
            field(text, change.after());
        }
        field(text, entry.reason());
        field(text, entry.traceId());
        field(text, entry.previousHash());
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(text.toString().getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 is required by every Java platform", e);
        }
    }

    private static void field(StringBuilder text, String value) {
        if (value == null) {
            text.append('-');
        } else {
            text.append(value.length()).append(':').append(value);
        }
        text.append('|');
    }

    private Entry entry(ResultSet rs) throws SQLException {
        return new Entry(
                rs.getObject("id", UUID.class),
                rs.getLong("sequence"),
                rs.getTimestamp("occurred_at").toInstant(),
                rs.getObject("actor_id", UUID.class),
                rs.getString("access_identity"),
                Action.valueOf(rs.getString("action")),
                rs.getObject("target_id", UUID.class),
                json.readValue(rs.getString("changes"), CHANGES),
                rs.getString("reason"),
                rs.getString("trace_id"),
                rs.getString("previous_hash"),
                rs.getString("hash"));
    }

    enum Target { SETTINGS, ACCOUNT, MISCONCEPTION }

    enum Action {
        SETTINGS_UPDATE(Target.SETTINGS),
        ACCOUNT_UPDATE(Target.ACCOUNT),
        MISCONCEPTION_REVIEW(Target.MISCONCEPTION);

        private final Target target;

        Action(Target target) {
            this.target = target;
        }

        Target target() {
            return target;
        }
    }

    /** {@code FieldChange}: one changed value, written as text. */
    record Change(String field, String before, String after) {
    }

    record Entry(UUID id, long sequence, Instant occurredAt, UUID actorId, String accessIdentity, Action action,
            UUID targetId, List<Change> changes, String reason, String traceId, String previousHash, String hash) {

        Entry withHash(String hash) {
            return new Entry(id, sequence, occurredAt, actorId, accessIdentity, action, targetId, changes, reason,
                    traceId, previousHash, hash);
        }
    }

    private record Link(long sequence, String hash) {
    }
}
