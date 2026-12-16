package app.bughunt.identity;

import java.util.Objects;

/**
 * The person Cloudflare Access let through on the administration host, read from the {@code Cf-Access-Jwt-Assertion}
 * token the server verified itself (docs/02-authentication-and-sessions.md section 7). Written in every audit entry.
 * Declared as a controller method parameter on {@code /v1/admin/*} handlers.
 */
public record AccessIdentity(String email) {

    public AccessIdentity {
        Objects.requireNonNull(email, "email");
    }
}
