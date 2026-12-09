package app.bughunt.platform;

import java.util.Objects;
import java.util.regex.Pattern;

/**
 * One invalid field: its JSON path (for example {@code hints[1].text}) and a code. Never the rejected value,
 * which may be personal data or learner text.
 *
 * <p>The path must match {@code FieldError.field} of the contract. A client may send any property name, such as
 * {@code display-name}; a name the contract cannot carry is reported as {@code body}.
 */
public record FieldViolation(String field, FieldErrorCode code) {

    private static final Pattern FIELD = Pattern.compile("^[A-Za-z0-9_.\\[\\]]{1,200}$");

    public FieldViolation {
        Objects.requireNonNull(field, "field");
        Objects.requireNonNull(code, "code");
        if (!FIELD.matcher(field).matches()) {
            field = "body";
        }
    }
}
