package app.bughunt.platform;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Supplier;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

/**
 * Idempotent actions (docs/04-idempotency-and-concurrency.md section 1.3).
 *
 * <ol>
 *   <li>Transaction 1 claims the key {@code IN_PROGRESS}, or finds it: same body completed, replay; same body in
 *       progress, 409 IDEMPOTENCY_REQUEST_IN_PROGRESS; other body, 422 IDEMPOTENCY_KEY_REUSED.</li>
 *   <li>Transaction 2 runs the action and stores its response with its effects: both commit or neither does.</li>
 *   <li>A business refusal rolls transaction 2 back; transaction 3 stores the refusal, so a retry gets it again.</li>
 *   <li>Any other failure releases the key: nothing committed, so a retry runs the action again.</li>
 * </ol>
 *
 * <p>A key left {@code IN_PROGRESS} for 60 seconds (process stopped before commit) may be claimed again: its
 * transaction 2 never committed. Keys expire after 24 hours.
 */
@Service
public class Idempotency {

    static final Duration STALE_AFTER = Duration.ofSeconds(60);
    static final Duration KEEP = Duration.ofHours(24);
    private static final int IN_PROGRESS_RETRY_SECONDS = 1;
    private static final TypeReference<List<FieldViolation>> VIOLATIONS = new TypeReference<>() {
    };

    private final JdbcClient jdbc;
    private final TransactionTemplate transactions;
    private final Clock clock;
    private final JsonMapper json;

    Idempotency(JdbcClient jdbc, PlatformTransactionManager transactionManager, Clock clock, JsonMapper json) {
        this.jdbc = jdbc;
        this.transactions = new TransactionTemplate(transactionManager);
        this.clock = clock;
        this.json = json;
    }

    /**
     * SHA-256 of the method, the path and the canonical body: two requests are the same intention only if all three
     * are equal.
     */
    public static byte[] fingerprint(String method, String path, byte[] canonicalBody) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            digest.update(method.getBytes(StandardCharsets.UTF_8));
            digest.update((byte) 0);
            digest.update(path.getBytes(StandardCharsets.UTF_8));
            digest.update((byte) 0);
            digest.update(canonicalBody);
            return digest.digest();
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 is required by every Java platform", e);
        }
    }

    /**
     * Runs {@code action} at most once for this account and key. Must be called outside any transaction: the action
     * gets its own, shared with the stored response.
     */
    public StoredResponse execute(UUID accountId, UUID key, byte[] requestHash, Supplier<StoredResponse> action) {
        if (TransactionSynchronizationManager.isActualTransactionActive()) {
            throw new IllegalStateException("Idempotency.execute must run outside a transaction");
        }
        if (requestHash.length != 32) {
            throw new IllegalArgumentException("Request hash must be a SHA-256 digest");
        }
        // Microseconds: the precision of timestamptz, so the claim time compares equal once stored.
        Instant claimedAt = clock.instant().truncatedTo(ChronoUnit.MICROS);
        Optional<StoredResponse> earlier =
                transactions.execute(status -> claim(accountId, key, requestHash, claimedAt));
        if (earlier.isPresent()) {
            return earlier.get();
        }
        Owner owner = new Owner(accountId, key, Timestamp.from(claimedAt));
        try {
            return transactions.execute(status -> {
                StoredResponse response = action.get();
                storeResponse(owner, response);
                return response;
            });
        } catch (KeyTakenOver lost) {
            throw ApiException.withRetryAfter(ErrorCode.IDEMPOTENCY_REQUEST_IN_PROGRESS, IN_PROGRESS_RETRY_SECONDS);
        } catch (ApiException refusal) {
            transactions.executeWithoutResult(status -> storeRefusal(owner, refusal));
            throw refusal;
        } catch (RuntimeException | Error failure) {
            release(owner);
            throw failure;
        }
    }

    /** Transaction 1. Empty when this request now owns the key; otherwise the stored outcome to replay. */
    private Optional<StoredResponse> claim(UUID accountId, UUID key, byte[] requestHash, Instant now) {
        boolean claimed = jdbc.sql("""
                        INSERT INTO platform.idempotency_keys
                            (account_id, key, request_hash, state, created_at, updated_at, expires_at)
                        VALUES (:account, :key, :hash, 'IN_PROGRESS', :now, :now, :expires)
                        ON CONFLICT (account_id, key) DO UPDATE SET
                            request_hash = EXCLUDED.request_hash, state = 'IN_PROGRESS',
                            response_status = NULL, response_location = NULL, response_body = NULL,
                            refusal_code = NULL, refusal_errors = NULL, refusal_remaining = NULL,
                            refusal_retry_after = NULL,
                            created_at = EXCLUDED.created_at, updated_at = EXCLUDED.updated_at,
                            expires_at = EXCLUDED.expires_at
                        WHERE idempotency_keys.expires_at <= :now
                           OR (idempotency_keys.state = 'IN_PROGRESS'
                               AND idempotency_keys.updated_at <= :staleBefore
                               AND idempotency_keys.request_hash = EXCLUDED.request_hash)
                        RETURNING true
                        """)
                .param("account", accountId)
                .param("key", key)
                .param("hash", requestHash)
                .param("now", Timestamp.from(now))
                .param("expires", Timestamp.from(now.plus(KEEP)))
                .param("staleBefore", Timestamp.from(now.minus(STALE_AFTER)))
                .query(Boolean.class)
                .optional()
                .orElse(false);
        if (claimed) {
            return Optional.empty();
        }
        Stored stored = jdbc.sql("""
                        SELECT request_hash, state, response_status, response_location, response_body,
                               refusal_code, refusal_errors::text AS refusal_errors, refusal_remaining,
                               refusal_retry_after
                        FROM platform.idempotency_keys
                        WHERE account_id = :account AND key = :key
                        FOR SHARE
                        """)
                .param("account", accountId)
                .param("key", key)
                .query((rs, row) -> new Stored(
                        rs.getBytes("request_hash"),
                        rs.getString("state"),
                        (Integer) rs.getObject("response_status"),
                        rs.getString("response_location"),
                        rs.getString("response_body"),
                        rs.getString("refusal_code"),
                        rs.getString("refusal_errors"),
                        (Integer) rs.getObject("refusal_remaining"),
                        (Integer) rs.getObject("refusal_retry_after")))
                .single();
        if (!Arrays.equals(stored.requestHash(), requestHash)) {
            throw ApiException.of(ErrorCode.IDEMPOTENCY_KEY_REUSED);
        }
        if ("IN_PROGRESS".equals(stored.state())) {
            throw ApiException.withRetryAfter(ErrorCode.IDEMPOTENCY_REQUEST_IN_PROGRESS, IN_PROGRESS_RETRY_SECONDS);
        }
        if (stored.refusalCode() != null) {
            throw refusal(stored);
        }
        return Optional.of(new StoredResponse(stored.status(), stored.location(), stored.body(), true));
    }

    private void storeResponse(Owner owner, StoredResponse response) {
        int updated = jdbc.sql("""
                        UPDATE platform.idempotency_keys
                        SET state = 'COMPLETED', response_status = :status, response_location = :location,
                            response_body = :body, updated_at = :now
                        WHERE account_id = :account AND key = :key AND state = 'IN_PROGRESS'
                          AND created_at = :claimedAt
                        """)
                .param("status", response.status())
                .param("location", response.location())
                .param("body", response.body())
                .param("now", Timestamp.from(clock.instant()))
                .param("account", owner.accountId())
                .param("key", owner.key())
                .param("claimedAt", owner.claimedAt())
                .update();
        if (updated != 1) {
            // Another request claimed the key after it went stale: roll this one back rather than run twice.
            throw new KeyTakenOver();
        }
    }

    private void storeRefusal(Owner owner, ApiException refusal) {
        jdbc.sql("""
                        UPDATE platform.idempotency_keys
                        SET state = 'COMPLETED', refusal_code = :code, refusal_errors = :errors::jsonb,
                            refusal_remaining = :remaining, refusal_retry_after = :retryAfter, updated_at = :now
                        WHERE account_id = :account AND key = :key AND state = 'IN_PROGRESS'
                          AND created_at = :claimedAt
                        """)
                .param("code", refusal.code().name())
                .param("errors", json.writeValueAsString(refusal.errors()))
                .param("remaining", refusal.remainingAttempts())
                .param("retryAfter", refusal.retryAfterSeconds())
                .param("now", Timestamp.from(clock.instant()))
                .param("account", owner.accountId())
                .param("key", owner.key())
                .param("claimedAt", owner.claimedAt())
                .update();
    }

    private void release(Owner owner) {
        jdbc.sql("DELETE FROM platform.idempotency_keys WHERE account_id = :account AND key = :key "
                        + "AND state = 'IN_PROGRESS' AND created_at = :claimedAt")
                .param("account", owner.accountId())
                .param("key", owner.key())
                .param("claimedAt", owner.claimedAt())
                .update();
    }

    private ApiException refusal(Stored stored) {
        ErrorCode code = ErrorCode.valueOf(stored.refusalCode());
        List<FieldViolation> errors = json.readValue(stored.refusalErrors(), VIOLATIONS);
        if (!errors.isEmpty()) {
            return ApiException.withErrors(code, errors);
        }
        if (stored.refusalRemaining() != null) {
            return ApiException.withRemainingAttempts(code, stored.refusalRemaining());
        }
        if (stored.refusalRetryAfter() != null) {
            return ApiException.withRetryAfter(code, stored.refusalRetryAfter());
        }
        return ApiException.of(code);
    }

    @Scheduled(fixedDelayString = "PT1H")
    void purgeExpired() {
        jdbc.sql("DELETE FROM platform.idempotency_keys WHERE expires_at <= :now")
                .param("now", Timestamp.from(clock.instant()))
                .update();
    }

    /** The claim this request holds: its claim time tells it apart from a later claim of a stale key. */
    private record Owner(UUID accountId, UUID key, Timestamp claimedAt) {
    }

    private static final class KeyTakenOver extends RuntimeException {

        KeyTakenOver() {
            super(null, null, false, false);
        }
    }

    private record Stored(byte[] requestHash, String state, Integer status, String location, String body,
            String refusalCode, String refusalErrors, Integer refusalRemaining, Integer refusalRetryAfter) {
    }
}
