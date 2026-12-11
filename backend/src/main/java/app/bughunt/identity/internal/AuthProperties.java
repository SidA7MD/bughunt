package app.bughunt.identity.internal;

import java.time.Duration;
import java.util.List;
import java.util.Objects;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Token and session rules (docs/02-authentication-and-sessions.md) and the keys they use. Keys come from the
 * environment, never from the repository; each has its own use (docs/07-security.md section 6).
 *
 * @param signingJwk         EC P-256 private key as a JWK (JSON), with its {@code kid}
 * @param previousPublicJwks public JWKs still accepted after a rotation, for one access-token lifetime
 * @param emailEncryptionKey base64 AES-256 key for the e-mail column
 * @param emailHmacKey       base64 HMAC-SHA256 key to find an account by e-mail
 * @param graceEncryptionKey base64 AES-256 key for the pair kept during the refresh grace window
 */
@ConfigurationProperties("bughunt.auth")
record AuthProperties(
        String issuer,
        String audience,
        Duration accessTokenLifetime,
        Duration refreshTokenLifetime,
        Duration refreshGrace,
        int maxActiveSessions,
        String signingJwk,
        List<String> previousPublicJwks,
        String emailEncryptionKey,
        String emailHmacKey,
        String graceEncryptionKey) {

    AuthProperties {
        Objects.requireNonNull(issuer, "bughunt.auth.issuer");
        Objects.requireNonNull(audience, "bughunt.auth.audience");
        Objects.requireNonNull(accessTokenLifetime, "bughunt.auth.access-token-lifetime");
        Objects.requireNonNull(refreshTokenLifetime, "bughunt.auth.refresh-token-lifetime");
        Objects.requireNonNull(refreshGrace, "bughunt.auth.refresh-grace");
        if (maxActiveSessions < 1) {
            throw new IllegalArgumentException("bughunt.auth.max-active-sessions must be positive");
        }
        requireSet(signingJwk, "BUGHUNT_AUTH_SIGNING_JWK");
        requireSet(emailEncryptionKey, "BUGHUNT_AUTH_EMAIL_ENCRYPTION_KEY");
        requireSet(emailHmacKey, "BUGHUNT_AUTH_EMAIL_HMAC_KEY");
        requireSet(graceEncryptionKey, "BUGHUNT_AUTH_GRACE_ENCRYPTION_KEY");
        previousPublicJwks = previousPublicJwks == null ? List.of() : List.copyOf(previousPublicJwks);
    }

    private static void requireSet(String value, String variable) {
        if (value == null || value.isBlank()) {
            throw new IllegalStateException("Missing secret " + variable + ": generate the keys with "
                    + "backend/tools/GenerateKeys.java (README, Commands)");
        }
    }
}
