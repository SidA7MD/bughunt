package app.bughunt.admin.internal;

import app.bughunt.admin.AuditLog;
import app.bughunt.identity.AccessIdentity;
import app.bughunt.platform.ApiException;
import app.bughunt.platform.ErrorCode;
import app.bughunt.platform.FieldErrorCode;
import app.bughunt.platform.FieldViolation;
import java.sql.Timestamp;
import java.time.Clock;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * updateSettings (docs/modules/admin.md section 2). New values apply to hunts and classes created afterwards: a hunt
 * copies its limits when it is created, so nothing here touches a running hunt. The change and its audit entry share
 * one transaction.
 */
@Service
class SettingsUpdates {

    private final JdbcSettings settings;
    private final Audit audit;
    private final JdbcClient jdbc;
    private final TransactionTemplate transactions;
    private final Clock clock;

    SettingsUpdates(JdbcSettings settings, Audit audit, JdbcClient jdbc, PlatformTransactionManager transactionManager,
            Clock clock) {
        this.settings = settings;
        this.audit = audit;
        this.jdbc = jdbc;
        this.transactions = new TransactionTemplate(transactionManager);
        this.clock = clock;
    }

    /** Order of checks: version (412), then bounds (422). Values equal to the current ones change nothing. */
    JdbcSettings.Revision update(UUID actorId, AccessIdentity identity, long expectedVersion,
            Map<Setting, Long> values, String reason) {
        return transactions.execute(status -> {
            jdbc.sql("SELECT key FROM admin.settings ORDER BY key FOR UPDATE").query(String.class).list();
            JdbcSettings.Revision current = settings.revision();
            if (current.version() != expectedVersion) {
                throw ApiException.of(ErrorCode.VERSION_MISMATCH);
            }
            List<FieldViolation> outOfBounds = new ArrayList<>();
            values.forEach((setting, value) -> {
                if (!setting.allows(value)) {
                    outOfBounds.add(new FieldViolation(setting.field(), FieldErrorCode.OUT_OF_RANGE));
                }
            });
            if (!outOfBounds.isEmpty()) {
                throw ApiException.withErrors(ErrorCode.SETTING_VALUE_INVALID, outOfBounds);
            }
            Map<Setting, Long> changed = new LinkedHashMap<>();
            values.forEach((setting, value) -> {
                if (setting.of(current.values()) != value.longValue()) {
                    changed.put(setting, value);
                }
            });
            if (changed.isEmpty()) {
                return current;
            }
            long next = current.version() + 1;
            Timestamp now = Timestamp.from(clock.instant());
            List<AuditLog.Change> changes = new ArrayList<>();
            changed.forEach((setting, value) -> {
                jdbc.sql("""
                                UPDATE admin.settings SET value = :value, version = :version, updated_at = :now
                                WHERE key = :key
                                """)
                        .param("value", value.intValue())
                        .param("version", next)
                        .param("now", now)
                        .param("key", setting.key())
                        .update();
                changes.add(new AuditLog.Change(setting.field(), Integer.toString(setting.of(current.values())),
                        Long.toString(value)));
            });
            audit.record(actorId, identity, AuditLog.Action.SETTINGS_UPDATE, null, changes, reason);
            return settings.revision();
        });
    }
}
