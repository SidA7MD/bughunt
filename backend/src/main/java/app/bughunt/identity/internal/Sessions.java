package app.bughunt.identity.internal;

import app.bughunt.identity.AccountDeleted;
import app.bughunt.identity.SessionsRevoked;
import app.bughunt.platform.ApiException;
import app.bughunt.platform.ErrorCode;
import app.bughunt.platform.Ids;
import java.nio.charset.StandardCharsets;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.json.JsonMapper;

/**
 * Sessions and their tokens (docs/02-authentication-and-sessions.md sections 2, 3 and 5; ADR 0013 for sign-in).
 *
 * <p>Refresh tokens are single use. A used token presented again revokes the whole session (theft detection), except
 * within the grace window when its successor was never used: then the same pair is returned, so a lost response never
 * signs the learner out.
 */
@Service
class Sessions {

    private static final String GRACE_PURPOSE = "identity.refresh_tokens.grace_pair";

    private final JdbcClient jdbc;
    private final Clock clock;
    private final Ids ids;
    private final Accounts accounts;
    private final AccessTokens accessTokens;
    private final AuthProperties properties;
    private final ApplicationEventPublisher events;
    private final JsonMapper json;
    private final byte[] graceKey;

    Sessions(JdbcClient jdbc, Clock clock, Ids ids, Accounts accounts, AccessTokens accessTokens,
            AuthProperties properties, ApplicationEventPublisher events, JsonMapper json) {
        this.jdbc = jdbc;
        this.clock = clock;
        this.ids = ids;
        this.accounts = accounts;
        this.accessTokens = accessTokens;
        this.properties = properties;
        this.events = events;
        this.json = json;
        this.graceKey = Secrets.key(properties.graceEncryptionKey(), "grace encryption key");
    }

    /** signIn: find or create the account, replace this installation's session, keep at most five active. */
    @Transactional
    SignedIn signIn(String email, Device device, String language) {
        Accounts.Account account = accounts.findOrCreateForUpdate(ids.next(), email, language);
        if (account.suspended()) {
            throw ApiException.of(ErrorCode.ACCOUNT_SUSPENDED);
        }
        Set<UUID> revoked = new HashSet<>(jdbc.sql("""
                        UPDATE identity.sessions SET revoked_at = :now
                        WHERE account_id = :account AND installation_id = :installation AND revoked_at IS NULL
                        RETURNING id
                        """)
                .param("now", now())
                .param("account", account.id())
                .param("installation", device.installationId())
                .query(UUID.class)
                .list());
        UUID sessionId = ids.next();
        jdbc.sql("""
                        INSERT INTO identity.sessions
                            (id, account_id, installation_id, platform, app_version, created_at, last_seen_at)
                        VALUES (:id, :account, :installation, :platform, :appVersion, :now, :now)
                        """)
                .param("id", sessionId)
                .param("account", account.id())
                .param("installation", device.installationId())
                .param("platform", device.platform())
                .param("appVersion", device.appVersion())
                .param("now", now())
                .update();
        revoked.addAll(jdbc.sql("""
                        UPDATE identity.sessions SET revoked_at = :now
                        WHERE id IN (SELECT id FROM identity.sessions
                                     WHERE account_id = :account AND revoked_at IS NULL
                                     ORDER BY created_at DESC, id DESC
                                     OFFSET :max)
                        RETURNING id
                        """)
                .param("now", now())
                .param("account", account.id())
                .param("max", properties.maxActiveSessions())
                .query(UUID.class)
                .list());
        if (!revoked.isEmpty()) {
            events.publishEvent(new SessionsRevoked(account.id(), revoked));
        }
        Pair pair = newPair(account.id(), sessionId, null);
        return new SignedIn(pair, account);
    }

    /** refreshTokens. Returns the outcome instead of throwing, so a reuse revocation commits before the 401. */
    @Transactional
    Refreshed refresh(String refreshToken) {
        byte[] hash = Secrets.sha256(refreshToken.getBytes(StandardCharsets.UTF_8));
        Optional<Stored> found = jdbc.sql("""
                        SELECT t.id, t.session_id, s.account_id, t.expires_at, t.used_at, t.replaced_by,
                               t.grace_pair_encrypted, s.revoked_at,
                               (SELECT n.used_at IS NOT NULL FROM identity.refresh_tokens n WHERE n.id = t.replaced_by)
                                   AS successor_used
                        FROM identity.refresh_tokens t JOIN identity.sessions s ON s.id = t.session_id
                        WHERE t.token_hash = :hash
                        FOR UPDATE OF s, t
                        """)
                .param("hash", hash)
                .query((rs, row) -> new Stored(
                        rs.getObject("id", UUID.class),
                        rs.getObject("session_id", UUID.class),
                        rs.getObject("account_id", UUID.class),
                        rs.getTimestamp("expires_at").toInstant(),
                        rs.getTimestamp("used_at") == null ? null : rs.getTimestamp("used_at").toInstant(),
                        rs.getString("grace_pair_encrypted"),
                        rs.getTimestamp("revoked_at") != null,
                        rs.getBoolean("successor_used")))
                .optional();
        Instant now = clock.instant();
        if (found.isEmpty() || found.get().sessionRevoked() || !found.get().expiresAt().isAfter(now)) {
            return Refreshed.invalid();
        }
        Stored token = found.get();
        Accounts.Account account = accounts.find(token.accountId()).orElseThrow();
        if (token.usedAt() == null) {
            Pair pair = newPair(token.accountId(), token.sessionId(), token.id());
            jdbc.sql("UPDATE identity.sessions SET last_seen_at = :now WHERE id = :id")
                    .param("now", now())
                    .param("id", token.sessionId())
                    .update();
            return Refreshed.of(new SignedIn(pair, account));
        }
        boolean inGrace = now.isBefore(token.usedAt().plus(properties.refreshGrace()));
        if (inGrace && token.gracePair() != null && !token.successorUsed()) {
            Pair pair = json.readValue(Secrets.open(graceKey, GRACE_PURPOSE, token.gracePair()), Pair.class);
            return Refreshed.of(new SignedIn(pair, account));
        }
        revoke(token.accountId(), Set.of(token.sessionId()));
        return Refreshed.reused();
    }

    /** logout: the session, its refresh tokens and its streams. */
    @Transactional
    void logout(UUID accountId, UUID sessionId) {
        revoke(accountId, Set.of(sessionId));
    }

    /**
     * deleteMyAccount (BR-16): runs inside the caller's transaction. Every module deletes its rows on
     * {@link AccountDeleted} in this same transaction; the account goes last, with its sessions.
     */
    void deleteAccount(UUID accountId) {
        revokeAll(accountId);
        events.publishEvent(new AccountDeleted(accountId));
        accounts.delete(accountId);
    }

    /**
     * Ends every active session of the account, in the caller's transaction (deletion, suspension). Their streams
     * close once the transaction commits; a refused refresh follows at the next call.
     */
    void revokeAll(UUID accountId) {
        Set<UUID> active = new HashSet<>(jdbc.sql("""
                        UPDATE identity.sessions SET revoked_at = :now
                        WHERE account_id = :account AND revoked_at IS NULL
                        RETURNING id
                        """)
                .param("now", now())
                .param("account", accountId)
                .query(UUID.class)
                .list());
        if (!active.isEmpty()) {
            events.publishEvent(new SessionsRevoked(accountId, active));
        }
    }

    /** The grace pair is kept only during the grace window. */
    @Scheduled(fixedDelayString = "PT1M")
    void forgetGracePairs() {
        jdbc.sql("UPDATE identity.refresh_tokens SET grace_pair_encrypted = NULL "
                        + "WHERE grace_pair_encrypted IS NOT NULL AND used_at < :before")
                .param("before", Timestamp.from(clock.instant().minus(properties.refreshGrace())))
                .update();
    }

    private void revoke(UUID accountId, Set<UUID> sessionIds) {
        List<UUID> revoked = jdbc.sql("""
                        UPDATE identity.sessions SET revoked_at = :now
                        WHERE id IN (:ids) AND revoked_at IS NULL
                        RETURNING id
                        """)
                .param("now", now())
                .param("ids", sessionIds)
                .query(UUID.class)
                .list();
        if (!revoked.isEmpty()) {
            events.publishEvent(new SessionsRevoked(accountId, Set.copyOf(revoked)));
        }
    }

    /** A new access token and refresh token; when rotating, the previous token is marked used and keeps the pair. */
    private Pair newPair(UUID accountId, UUID sessionId, UUID previousTokenId) {
        AccessTokens.Issued access = accessTokens.issue(accountId, sessionId);
        String refresh = Secrets.randomToken();
        Instant now = clock.instant();
        Instant refreshExpiresAt = now.plus(properties.refreshTokenLifetime()).truncatedTo(ChronoUnit.SECONDS);
        UUID tokenId = ids.next();
        jdbc.sql("""
                        INSERT INTO identity.refresh_tokens (id, session_id, token_hash, created_at, expires_at)
                        VALUES (:id, :session, :hash, :now, :expires)
                        """)
                .param("id", tokenId)
                .param("session", sessionId)
                .param("hash", Secrets.sha256(refresh.getBytes(StandardCharsets.UTF_8)))
                .param("now", Timestamp.from(now))
                .param("expires", Timestamp.from(refreshExpiresAt))
                .update();
        Pair pair = new Pair(access.token(), access.expiresAt(), refresh, refreshExpiresAt);
        if (previousTokenId != null) {
            jdbc.sql("""
                            UPDATE identity.refresh_tokens
                            SET used_at = :now, replaced_by = :next, grace_pair_encrypted = :pair
                            WHERE id = :id
                            """)
                    .param("now", Timestamp.from(now))
                    .param("next", tokenId)
                    .param("pair", Secrets.seal(graceKey, GRACE_PURPOSE, json.writeValueAsString(pair)))
                    .param("id", previousTokenId)
                    .update();
        }
        return pair;
    }

    private Timestamp now() {
        return Timestamp.from(clock.instant());
    }

    record Device(UUID installationId, String platform, String appVersion) {
    }

    record Pair(String accessToken, Instant accessTokenExpiresAt, String refreshToken, Instant refreshTokenExpiresAt) {
    }

    record SignedIn(Pair pair, Accounts.Account account) {
    }

    record Refreshed(SignedIn signedIn, ErrorCode refusal) {

        static Refreshed of(SignedIn signedIn) {
            return new Refreshed(signedIn, null);
        }

        static Refreshed invalid() {
            return new Refreshed(null, ErrorCode.REFRESH_TOKEN_INVALID);
        }

        static Refreshed reused() {
            return new Refreshed(null, ErrorCode.REFRESH_TOKEN_REUSED);
        }
    }

    private record Stored(UUID id, UUID sessionId, UUID accountId, Instant expiresAt, Instant usedAt, String gracePair,
            boolean sessionRevoked, boolean successorUsed) {
    }
}
