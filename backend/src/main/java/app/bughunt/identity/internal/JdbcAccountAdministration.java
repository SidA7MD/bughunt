package app.bughunt.identity.internal;

import app.bughunt.identity.AccountAdministration;
import app.bughunt.identity.Role;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/** {@link AccountAdministration} on {@code identity.accounts}; suspension revokes sessions through {@link Sessions}. */
@Service
class JdbcAccountAdministration implements AccountAdministration {

    private final Accounts accounts;
    private final Sessions sessions;

    JdbcAccountAdministration(Accounts accounts, Sessions sessions) {
        this.accounts = accounts;
        this.sessions = sessions;
    }

    @Override
    public List<Account> page(Position after, int limit) {
        return accounts.page(after == null ? null : after.createdAt(), after == null ? null : after.id(), limit)
                .stream().map(JdbcAccountAdministration::view).toList();
    }

    @Override
    public Optional<Account> findByEmail(String email) {
        return accounts.findByEmail(email).map(JdbcAccountAdministration::view);
    }

    @Override
    public Optional<Account> find(UUID accountId) {
        return accounts.find(accountId).map(JdbcAccountAdministration::view);
    }

    @Override
    public Optional<Account> lock(UUID accountId) {
        inTransaction();
        return accounts.findForUpdate(accountId).map(JdbcAccountAdministration::view);
    }

    @Override
    public Account change(UUID accountId, Set<Role> roles, boolean suspended) {
        inTransaction();
        if (!roles.contains(Role.LEARNER)) {
            throw new IllegalArgumentException("Every account is a learner");
        }
        Accounts.Account changed = accounts.setRolesAndStatus(accountId, roles, suspended);
        if (suspended) {
            sessions.revokeAll(accountId);
        }
        return view(changed);
    }

    private static Account view(Accounts.Account account) {
        return new Account(account.id(), account.email(), account.displayName(), account.roles(), account.suspended(),
                account.createdAt(), account.version());
    }

    private static void inTransaction() {
        if (!TransactionSynchronizationManager.isActualTransactionActive()) {
            throw new IllegalStateException("Account administration writes run in the caller's transaction");
        }
    }
}
