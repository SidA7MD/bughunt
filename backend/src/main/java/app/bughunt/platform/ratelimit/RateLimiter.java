package app.bughunt.platform.ratelimit;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.HexFormat;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

/**
 * Fixed-window counters in PostgreSQL (ADR 0010): one atomic upsert per request, no lock held, no network call.
 *
 * <p>The subject (an address or an account) is stored as a SHA-256 digest, never in clear, and windows are purged
 * an hour after they end.
 */
@Service
class RateLimiter {

    private static final Duration KEEP = Duration.ofHours(1);

    private final JdbcClient jdbc;
    private final Clock clock;

    RateLimiter(JdbcClient jdbc, Clock clock) {
        this.jdbc = jdbc;
        this.clock = clock;
    }

    Decision consume(RateLimitPolicy policy, String subject) {
        long now = clock.instant().getEpochSecond();
        long windowStart = now - Math.floorMod(now, policy.windowSeconds());
        int hits = jdbc.sql("""
                        INSERT INTO platform.rate_limit_windows (bucket, window_start, hits)
                        VALUES (:bucket, :windowStart, 1)
                        ON CONFLICT (bucket, window_start) DO UPDATE SET hits = rate_limit_windows.hits + 1
                        RETURNING hits
                        """)
                .param("bucket", policy.name() + ":" + digest(subject))
                .param("windowStart", Timestamp.from(Instant.ofEpochSecond(windowStart)))
                .query(Integer.class)
                .single();
        int resetSeconds = (int) Math.max(1, windowStart + policy.windowSeconds() - now);
        return new Decision(policy, hits <= policy.quota(), Math.max(0, policy.quota() - hits), resetSeconds);
    }

    @Scheduled(fixedDelayString = "PT5M")
    void purge() {
        jdbc.sql("DELETE FROM platform.rate_limit_windows WHERE window_start < :before")
                .param("before", Timestamp.from(clock.instant().minus(KEEP)))
                .update();
    }

    private static String digest(String subject) {
        try {
            byte[] hash = MessageDigest.getInstance("SHA-256").digest(subject.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(hash);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 is required by every Java platform", e);
        }
    }

    record Decision(RateLimitPolicy policy, boolean allowed, int remaining, int resetSeconds) {

        /** {@code RateLimit-Policy} structured field (draft-ietf-httpapi-ratelimit-headers-11). */
        String policyHeader() {
            return "\"" + policy.name() + "\";q=" + policy.quota() + ";w=" + policy.windowSeconds();
        }

        /** {@code RateLimit} structured field: remaining requests and seconds to reset. */
        String limitHeader() {
            return "\"" + policy.name() + "\";r=" + remaining + ";t=" + resetSeconds;
        }
    }
}
