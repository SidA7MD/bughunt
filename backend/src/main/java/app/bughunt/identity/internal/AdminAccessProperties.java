package app.bughunt.identity.internal;

import java.util.Locale;
import java.util.Objects;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * The administration host and its Cloudflare Access application (ADR 0007, docs/02-authentication-and-sessions.md
 * section 7). None of these values is a secret: the server only checks tokens with the public keys of the team.
 *
 * @param host     the only host that serves {@code /v1/admin/*}; any other host answers 404
 * @param issuer   the Access team domain, {@code https://<team>.cloudflareaccess.com}; blank refuses every token
 * @param audience the application audience tag of the Access application; blank refuses every token
 * @param certsUrl public keys of the team; blank means {@code <issuer>/cdn-cgi/access/certs}
 * @param jwks     public keys as a JWK set (JSON) instead of {@code certsUrl}, for tests and local runs
 */
@ConfigurationProperties("bughunt.admin-access")
record AdminAccessProperties(String host, String issuer, String audience, String certsUrl, String jwks) {

    AdminAccessProperties {
        Objects.requireNonNull(host, "bughunt.admin-access.host");
        if (host.isBlank()) {
            throw new IllegalArgumentException("bughunt.admin-access.host must not be blank");
        }
        host = host.strip().toLowerCase(Locale.ROOT);
        issuer = blankToNull(issuer);
        audience = blankToNull(audience);
        certsUrl = blankToNull(certsUrl);
        jwks = blankToNull(jwks);
    }

    /** Without an issuer and an audience no Access token can be checked: administration stays closed. */
    boolean configured() {
        return issuer != null && audience != null;
    }

    String keysUrl() {
        return certsUrl != null ? certsUrl : issuer + "/cdn-cgi/access/certs";
    }

    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value.strip();
    }
}
