package app.bughunt.admin.internal;

import app.bughunt.admin.AuditLog;
import app.bughunt.identity.AccessIdentity;
import app.bughunt.identity.AccountAdministration;
import app.bughunt.identity.Role;
import app.bughunt.platform.ApiException;
import app.bughunt.platform.ErrorCode;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * updateAdminAccount (docs/modules/admin.md section 3). Two-person rule: an administrator never changes their own
 * roles or status. The change, the revoked sessions of a suspension and the audit entry share one transaction.
 */
@Service
class AccountUpdates {

    private final AccountAdministration accounts;
    private final Audit audit;
    private final TransactionTemplate transactions;

    AccountUpdates(AccountAdministration accounts, Audit audit, PlatformTransactionManager transactionManager) {
        this.accounts = accounts;
        this.audit = audit;
        this.transactions = new TransactionTemplate(transactionManager);
    }

    /** Order of checks: self (403), existence (404), version (412). Unchanged values leave no entry. */
    AccountAdministration.Account update(UUID actorId, AccessIdentity identity, UUID accountId, long expectedVersion,
            Optional<Set<Role>> roles, Optional<Boolean> suspended, String reason) {
        if (actorId.equals(accountId)) {
            throw ApiException.of(ErrorCode.SELF_ROLE_CHANGE_FORBIDDEN);
        }
        return transactions.execute(status -> {
            AccountAdministration.Account current = accounts.lock(accountId)
                    .orElseThrow(() -> ApiException.of(ErrorCode.NOT_FOUND));
            if (current.version() != expectedVersion) {
                throw ApiException.of(ErrorCode.VERSION_MISMATCH);
            }
            Set<Role> newRoles = roles.orElse(current.roles());
            boolean newSuspended = suspended.orElse(current.suspended());
            List<AuditLog.Change> changes = new ArrayList<>();
            if (!newRoles.equals(current.roles())) {
                changes.add(new AuditLog.Change("roles", text(current.roles()), text(newRoles)));
            }
            if (newSuspended != current.suspended()) {
                changes.add(new AuditLog.Change("status", status(current.suspended()), status(newSuspended)));
            }
            if (changes.isEmpty()) {
                return current;
            }
            AccountAdministration.Account changed = accounts.change(accountId, newRoles, newSuspended);
            audit.record(actorId, identity, AuditLog.Action.ACCOUNT_UPDATE, accountId, changes, reason);
            return changed;
        });
    }

    /** Roles as the contract orders them, comma separated: {@code LEARNER,INSTRUCTOR}. */
    static String text(Set<Role> roles) {
        return roles.stream().sorted().map(Role::name).collect(Collectors.joining(","));
    }

    static String status(boolean suspended) {
        return suspended ? "SUSPENDED" : "ACTIVE";
    }
}
