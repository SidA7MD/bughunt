package app.bughunt.platform;

import java.util.Objects;

/**
 * One invalid field: its JSON path (for example {@code hints[1].text}) and a code. Never the rejected value,
 * which may be personal data or learner text.
 */
public record FieldViolation(String field, FieldErrorCode code) {

    public FieldViolation {
        Objects.requireNonNull(field, "field");
        Objects.requireNonNull(code, "code");
    }
}
