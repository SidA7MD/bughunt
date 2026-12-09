package app.bughunt.identity;

/** Who may call an operation: the {@code x-roles} values of the contract. */
public enum Audience {
    /** No token. */
    PUBLIC,
    /** Any signed-in account. */
    ANY,
    LEARNER,
    INSTRUCTOR,
    ADMIN
}
