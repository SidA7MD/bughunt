package app.bughunt.identity;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * Public interface of the Identity module for administrators (docs/modules/admin.md section 1): find accounts, change
 * their roles and status. The Admin module decides who may change what and writes the audit entry; the writes here
 * run in its transaction.
 */
public interface AccountAdministration {

    /** Newest first, after the given position when there is one. */
    List<Account> page(Position after, int limit);

    /** The account of this exact address (normalised as at sign-in). */
    Optional<Account> findByEmail(String email);

    Optional<Account> find(UUID accountId);

    /** The account, locked until the caller's transaction ends. Must run in a transaction. */
    Optional<Account> lock(UUID accountId);

    /**
     * New roles and status of a locked account, one version later. Suspension revokes every session at once; the
     * streams of those sessions close when the transaction commits. Must run in the transaction that locked it.
     */
    Account change(UUID accountId, Set<Role> roles, boolean suspended);

    record Account(UUID id, String email, String displayName, Set<Role> roles, boolean suspended, Instant createdAt,
            int version) {

        public Account {
            roles = Set.copyOf(roles);
        }
    }

    record Position(Instant createdAt, UUID id) {
    }
}
