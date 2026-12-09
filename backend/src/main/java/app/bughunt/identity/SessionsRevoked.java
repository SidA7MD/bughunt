package app.bughunt.identity;

import java.util.Set;
import java.util.UUID;

/** Published when sessions end (logout, sign-in beyond the limit, refresh reuse, deletion): their streams close. */
public record SessionsRevoked(UUID accountId, Set<UUID> sessionIds) {

    public SessionsRevoked {
        sessionIds = Set.copyOf(sessionIds);
    }
}
