package app.bughunt.catalog;

import java.util.UUID;

/**
 * Published inside the transaction that deletes a DRAFT or REJECTED misconception (archiveMisconception). Only its
 * author's TRIAL hunts can point at it: the Game module deletes them in the same transaction.
 */
public record MisconceptionDeleted(UUID misconceptionId) {
}
