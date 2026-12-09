package app.bughunt.identity;

import java.time.Instant;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

/**
 * The signed-in account of the current request, read from the database at every request: roles and status never
 * come from the token (docs/02-authentication-and-sessions.md section 2). Declared as a controller method parameter.
 *
 * @param tokenExpiresAt end of the access token: an event stream closes then (docs/06-realtime.md section 4)
 */
public record Caller(UUID accountId, UUID sessionId, Set<Role> roles, boolean suspended, Instant tokenExpiresAt) {

    public Caller {
        Objects.requireNonNull(accountId, "accountId");
        Objects.requireNonNull(sessionId, "sessionId");
        Objects.requireNonNull(tokenExpiresAt, "tokenExpiresAt");
        roles = Set.copyOf(roles);
    }

    public boolean has(Role role) {
        return roles.contains(role);
    }
}
