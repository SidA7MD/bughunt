package app.bughunt.platform;

/** Code of one field error in {@code Problem.errors}, as listed in {@code FieldError.code} of the contract. */
public enum FieldErrorCode {
    REQUIRED,
    TOO_SHORT,
    TOO_LONG,
    PATTERN,
    OUT_OF_RANGE,
    NOT_ALLOWED,
    INVALID_FORMAT
}
