package app.bughunt.identity.internal;

import app.bughunt.identity.Role;
import java.sql.Array;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.text.Normalizer;
import java.time.Clock;
import java.time.Instant;
import java.util.Arrays;
import java.util.EnumSet;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** Accounts in {@code identity.accounts}. The address is sealed and found by HMAC; it is never logged. */
@Repository
class Accounts {

    private static final String EMAIL_PURPOSE = "identity.accounts.email";
    private static final String COLUMNS = "id, email_encrypted, roles, status, language, display_name, version, created_at";

    private final JdbcClient jdbc;
    private final Clock clock;
    private final byte[] emailKey;
    private final byte[] emailHmacKey;

    Accounts(JdbcClient jdbc, Clock clock, AuthProperties properties) {
        this.jdbc = jdbc;
        this.clock = clock;
        this.emailKey = Secrets.key(properties.emailEncryptionKey(), "email encryption key");
        this.emailHmacKey = Secrets.key(properties.emailHmacKey(), "email HMAC key");
    }

    /** Trimmed, NFC, lower case: the same person types the same address. */
    static String normalize(String email) {
        return Normalizer.normalize(email.strip(), Normalizer.Form.NFC).toLowerCase(Locale.ROOT);
    }

    /** The account of this address, created as LEARNER on first sign-in, locked for the rest of the transaction. */
    Account findOrCreateForUpdate(UUID newId, String email, String language) {
        String normalized = normalize(email);
        byte[] hmac = Secrets.hmac(emailHmacKey, normalized);
        Timestamp now = Timestamp.from(clock.instant());
        jdbc.sql("""
                        INSERT INTO identity.accounts
                            (id, email_hmac, email_encrypted, roles, status, language, created_at, updated_at)
                        VALUES (:id, :hmac, :sealed, ARRAY['LEARNER'], 'ACTIVE', :language, :now, :now)
                        ON CONFLICT (email_hmac) DO NOTHING
                        """)
                .param("id", newId)
                .param("hmac", hmac)
                .param("sealed", Secrets.seal(emailKey, EMAIL_PURPOSE, normalized))
                .param("language", language)
                .param("now", now)
                .update();
        return jdbc.sql("SELECT " + COLUMNS + " FROM identity.accounts WHERE email_hmac = :hmac FOR UPDATE")
                .param("hmac", hmac)
                .query(this::account)
                .single();
    }

    Optional<Account> find(UUID id) {
        return jdbc.sql("SELECT " + COLUMNS + " FROM identity.accounts WHERE id = :id")
                .param("id", id)
                .query(this::account)
                .optional();
    }

    /** Applies the change only if the version is still the one the caller saw; empty otherwise. */
    Optional<Account> update(UUID id, int expectedVersion, Optional<String> displayName, Optional<String> language) {
        return jdbc.sql("""
                        UPDATE identity.accounts
                        SET display_name = CASE WHEN :setName THEN :displayName ELSE display_name END,
                            language = COALESCE(:language, language),
                            version = version + 1,
                            updated_at = :now
                        WHERE id = :id AND version = :version
                        RETURNING
                        """ + COLUMNS)
                .param("setName", displayName.isPresent())
                .param("displayName", displayName.orElse(null))
                .param("language", language.orElse(null))
                .param("now", Timestamp.from(clock.instant()))
                .param("id", id)
                .param("version", expectedVersion)
                .query(this::account)
                .optional();
    }

    Optional<Account> findForUpdate(UUID id) {
        return jdbc.sql("SELECT " + COLUMNS + " FROM identity.accounts WHERE id = :id FOR UPDATE")
                .param("id", id)
                .query(this::account)
                .optional();
    }

    /** By the HMAC of the normalised address: the sealed column is never searched. */
    Optional<Account> findByEmail(String email) {
        return jdbc.sql("SELECT " + COLUMNS + " FROM identity.accounts WHERE email_hmac = :hmac")
                .param("hmac", Secrets.hmac(emailHmacKey, normalize(email)))
                .query(this::account)
                .optional();
    }

    /** Newest first; after {@code (createdAt, id)} when given. */
    List<Account> page(Instant afterCreatedAt, UUID afterId, int limit) {
        return jdbc.sql("SELECT " + COLUMNS + """
                         FROM identity.accounts
                        WHERE :afterId::uuid IS NULL OR (created_at, id) < (:afterCreatedAt::timestamptz, :afterId::uuid)
                        ORDER BY created_at DESC, id DESC
                        LIMIT :limit
                        """)
                .param("afterCreatedAt", afterCreatedAt == null ? null : Timestamp.from(afterCreatedAt))
                .param("afterId", afterId)
                .param("limit", limit)
                .query(this::account)
                .list();
    }

    /** Roles and status of a locked account, one version later. */
    Account setRolesAndStatus(UUID id, Set<Role> roles, boolean suspended) {
        return jdbc.sql("""
                        UPDATE identity.accounts
                        SET roles = :roles, status = :status, version = version + 1, updated_at = :now
                        WHERE id = :id
                        RETURNING
                        """ + COLUMNS)
                .param("roles", roles.stream().map(Role::name).sorted().toArray(String[]::new))
                .param("status", suspended ? "SUSPENDED" : "ACTIVE")
                .param("now", Timestamp.from(clock.instant()))
                .param("id", id)
                .query(this::account)
                .single();
    }

    /** Sessions and refresh tokens go with it (ON DELETE CASCADE). */
    void delete(UUID id) {
        jdbc.sql("DELETE FROM identity.accounts WHERE id = :id").param("id", id).update();
    }

    private Account account(ResultSet rs, int row) throws SQLException {
        return new Account(
                rs.getObject("id", UUID.class),
                Secrets.open(emailKey, EMAIL_PURPOSE, rs.getString("email_encrypted")),
                roles(rs.getArray("roles")),
                "SUSPENDED".equals(rs.getString("status")),
                rs.getString("language"),
                rs.getString("display_name"),
                rs.getInt("version"),
                rs.getTimestamp("created_at").toInstant());
    }

    static Set<Role> roles(Array array) throws SQLException {
        Set<Role> roles = EnumSet.noneOf(Role.class);
        Arrays.stream((Object[]) array.getArray()).map(r -> Role.valueOf((String) r)).forEach(roles::add);
        return roles;
    }

    record Account(UUID id, String email, Set<Role> roles, boolean suspended, String language, String displayName,
            int version, Instant createdAt) {
    }
}
