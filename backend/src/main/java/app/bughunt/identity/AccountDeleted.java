package app.bughunt.identity;

import java.util.UUID;

/**
 * Published inside the transaction that deletes an account (BR-16). Each module deletes its own rows for this account
 * in the same transaction, so a deletion is all or nothing.
 */
public record AccountDeleted(UUID accountId) {
}
