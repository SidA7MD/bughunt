package app.bughunt.admin.internal;

import app.bughunt.identity.Access;
import app.bughunt.identity.AccessIdentity;
import app.bughunt.identity.AccountAdministration;
import app.bughunt.identity.Audience;
import app.bughunt.identity.Caller;
import app.bughunt.identity.Role;
import app.bughunt.platform.ApiException;
import app.bughunt.platform.Cursors;
import app.bughunt.platform.ETags;
import app.bughunt.platform.ErrorCode;
import app.bughunt.platform.FieldErrorCode;
import app.bughunt.platform.FieldViolation;
import java.time.Instant;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.databind.JsonNode;

/** Accounts seen by an administrator (docs/modules/admin.md section 1). Only the update is audited. */
@RestController
class AccountsController {

    private static final String BASE = "/v1/admin/accounts";
    private static final String PRIVATE = "private, no-cache";
    private static final String CURSOR_CONTEXT = "admin-accounts";
    private static final int DEFAULT_LIMIT = 20;
    private static final int MAX_LIMIT = 50;
    private static final int MAX_ROLES = 3;

    private final AccountAdministration accounts;
    private final AccountUpdates updates;
    private final Cursors cursors;

    AccountsController(AccountAdministration accounts, AccountUpdates updates, Cursors cursors) {
        this.accounts = accounts;
        this.updates = updates;
        this.cursors = cursors;
    }

    @GetMapping(BASE)
    @Access(Audience.ADMIN)
    ResponseEntity<Page> listAdminAccounts(@RequestParam(required = false) String email,
            @RequestParam(required = false) Integer limit, @RequestParam(required = false) String cursor) {
        int size = limit(limit);
        if (email != null) {
            if (email.length() > 254 || !email.contains("@")) {
                throw invalid("email", FieldErrorCode.INVALID_FORMAT);
            }
            List<View> match = accounts.findByEmail(email).map(AccountsController::view).stream().toList();
            return ResponseEntity.ok().header(HttpHeaders.CACHE_CONTROL, "no-store").body(new Page(match, null));
        }
        AccountAdministration.Position after = cursor == null ? null : position(cursors.decode(CURSOR_CONTEXT, cursor));
        List<AccountAdministration.Account> rows = accounts.page(after, size + 1);
        String next = null;
        if (rows.size() > size) {
            rows = rows.subList(0, size);
            AccountAdministration.Account last = rows.getLast();
            next = cursors.encode(CURSOR_CONTEXT,
                    ChronoUnit.MICROS.between(Instant.EPOCH, last.createdAt()) + "|" + last.id());
        }
        return ResponseEntity.ok().header(HttpHeaders.CACHE_CONTROL, "no-store")
                .body(new Page(rows.stream().map(AccountsController::view).toList(), next));
    }

    @GetMapping(BASE + "/{accountId}")
    @Access(Audience.ADMIN)
    ResponseEntity<View> getAdminAccount(@PathVariable UUID accountId,
            @RequestHeader(name = HttpHeaders.IF_NONE_MATCH, required = false) String ifNoneMatch) {
        AccountAdministration.Account account = accounts.find(accountId)
                .orElseThrow(() -> ApiException.of(ErrorCode.NOT_FOUND));
        String etag = "\"" + account.version() + "\"";
        if (ETags.matches(ifNoneMatch, etag)) {
            return ResponseEntity.status(HttpStatus.NOT_MODIFIED).eTag(etag).build();
        }
        return ResponseEntity.ok().eTag(etag).header(HttpHeaders.CACHE_CONTROL, PRIVATE).body(view(account));
    }

    /** JSON Merge Patch (RFC 7396) of roles and status, with a required reason; audited. */
    @PatchMapping(path = BASE + "/{accountId}", consumes = "application/merge-patch+json")
    @Access(Audience.ADMIN)
    ResponseEntity<View> updateAdminAccount(Caller caller, AccessIdentity identity, @PathVariable UUID accountId,
            @RequestHeader(HttpHeaders.IF_MATCH) String ifMatch, @RequestBody JsonNode patch) {
        long version = AdminPatches.version(ifMatch);
        AdminPatches.requireObject(patch);
        List<FieldViolation> errors = new ArrayList<>();
        Optional<Set<Role>> roles = Optional.empty();
        Optional<Boolean> suspended = Optional.empty();
        for (String name : patch.propertyNames()) {
            switch (name) {
                case AdminPatches.REASON -> {
                    // Checked below, whether present or not.
                }
                case "roles" -> roles = roles(patch.get(name), errors);
                case "status" -> suspended = status(patch.get(name), errors);
                default -> errors.add(new FieldViolation(name, FieldErrorCode.NOT_ALLOWED));
            }
        }
        String reason = AdminPatches.reason(patch, errors);
        if (errors.isEmpty() && roles.isEmpty() && suspended.isEmpty()) {
            errors.add(new FieldViolation("body", FieldErrorCode.REQUIRED));
        }
        AdminPatches.failIfAny(errors);
        AccountAdministration.Account updated = updates.update(caller.accountId(), identity, accountId, version, roles,
                suspended, reason);
        return ResponseEntity.ok().eTag("\"" + updated.version() + "\"").header(HttpHeaders.CACHE_CONTROL, PRIVATE)
                .body(view(updated));
    }

    /** One to three known roles, no repeat, LEARNER among them. */
    private static Optional<Set<Role>> roles(JsonNode value, List<FieldViolation> errors) {
        if (value.isNull()) {
            errors.add(new FieldViolation("roles", FieldErrorCode.REQUIRED));
            return Optional.empty();
        }
        if (!value.isArray()) {
            errors.add(new FieldViolation("roles", FieldErrorCode.INVALID_FORMAT));
            return Optional.empty();
        }
        if (value.isEmpty()) {
            errors.add(new FieldViolation("roles", FieldErrorCode.TOO_SHORT));
            return Optional.empty();
        }
        if (value.size() > MAX_ROLES) {
            errors.add(new FieldViolation("roles", FieldErrorCode.TOO_LONG));
            return Optional.empty();
        }
        Set<Role> roles = EnumSet.noneOf(Role.class);
        for (JsonNode item : value) {
            Role role = item.isString() ? role(item.asString()) : null;
            if (role == null || !roles.add(role)) {
                errors.add(new FieldViolation("roles", FieldErrorCode.INVALID_FORMAT));
                return Optional.empty();
            }
        }
        if (!roles.contains(Role.LEARNER)) {
            errors.add(new FieldViolation("roles", FieldErrorCode.REQUIRED));
            return Optional.empty();
        }
        return Optional.of(roles);
    }

    private static Role role(String name) {
        for (Role role : Role.values()) {
            if (role.name().equals(name)) {
                return role;
            }
        }
        return null;
    }

    private static Optional<Boolean> status(JsonNode value, List<FieldViolation> errors) {
        if (value.isNull()) {
            errors.add(new FieldViolation("status", FieldErrorCode.REQUIRED));
        } else if (value.isString() && value.asString().equals("ACTIVE")) {
            return Optional.of(false);
        } else if (value.isString() && value.asString().equals("SUSPENDED")) {
            return Optional.of(true);
        } else {
            errors.add(new FieldViolation("status", FieldErrorCode.INVALID_FORMAT));
        }
        return Optional.empty();
    }

    private static View view(AccountAdministration.Account account) {
        return new View(account.id(), account.email(), account.displayName(),
                account.roles().stream().sorted().map(Role::name).toList(),
                AccountUpdates.status(account.suspended()),
                DateTimeFormatter.ISO_INSTANT.format(account.createdAt().truncatedTo(ChronoUnit.SECONDS)),
                account.version());
    }

    private static AccountAdministration.Position position(String text) {
        int separator = text.indexOf('|');
        try {
            return new AccountAdministration.Position(Instant.EPOCH.plus(Long.parseLong(text.substring(0, separator)),
                    ChronoUnit.MICROS), UUID.fromString(text.substring(separator + 1)));
        } catch (RuntimeException e) {
            throw invalid("cursor", FieldErrorCode.INVALID_FORMAT);
        }
    }

    private static int limit(Integer limit) {
        if (limit == null) {
            return DEFAULT_LIMIT;
        }
        if (limit < 1 || limit > MAX_LIMIT) {
            throw invalid("limit", FieldErrorCode.OUT_OF_RANGE);
        }
        return limit;
    }

    private static ApiException invalid(String field, FieldErrorCode code) {
        return ApiException.withErrors(ErrorCode.VALIDATION_FAILED, List.of(new FieldViolation(field, code)));
    }

    /** {@code AdminAccount}. */
    record View(UUID id, String email, String displayName, List<String> roles, String status, String createdAt,
            long version) {
    }

    /** {@code AdminAccountPage}. */
    record Page(List<View> items, String nextCursor) {
    }
}
