package app.bughunt.platform;

import jakarta.validation.ConstraintViolation;
import jakarta.validation.Validator;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Component;

/**
 * Bean validation of a body that a controller had to read by hand, such as a JSON Merge Patch merged onto the stored
 * resource: the same field codes as a body checked by {@code @Valid} (docs/03-errors.md).
 */
@Component
public class BodyValidation {

    private static final Map<String, FieldErrorCode> CONSTRAINTS = Map.of(
            "NotNull", FieldErrorCode.REQUIRED,
            "NotBlank", FieldErrorCode.REQUIRED,
            "NotEmpty", FieldErrorCode.REQUIRED,
            "Pattern", FieldErrorCode.PATTERN,
            "Min", FieldErrorCode.OUT_OF_RANGE,
            "Max", FieldErrorCode.OUT_OF_RANGE);

    private final Validator validator;

    BodyValidation(Validator validator) {
        this.validator = validator;
    }

    /** Refuses the body with VALIDATION_FAILED and every field error, in field order. */
    public <T> void check(T body) {
        List<FieldViolation> errors = validator.validate(body).stream()
                .map(BodyValidation::violation)
                .sorted(Comparator.comparing(FieldViolation::field))
                .toList();
        if (!errors.isEmpty()) {
            throw ApiException.withErrors(ErrorCode.VALIDATION_FAILED, errors);
        }
    }

    private static FieldViolation violation(ConstraintViolation<?> violation) {
        // Container elements read "symptoms[0].<list element>": the contract's path is "symptoms[0]".
        String field = violation.getPropertyPath().toString().replaceAll("\\.<[^>]+>", "");
        String constraint = violation.getConstraintDescriptor().getAnnotation().annotationType().getSimpleName();
        FieldErrorCode code = "Size".equals(constraint) ? sizeCode(violation)
                : CONSTRAINTS.getOrDefault(constraint, FieldErrorCode.INVALID_FORMAT);
        return new FieldViolation(field.isEmpty() ? "body" : field, code);
    }

    private static FieldErrorCode sizeCode(ConstraintViolation<?> violation) {
        Object min = violation.getConstraintDescriptor().getAttributes().get("min");
        Object value = violation.getInvalidValue();
        int length = value instanceof CharSequence text ? text.length()
                : value instanceof Collection<?> items ? items.size() : -1;
        return min instanceof Integer minimum && length >= 0 && length < minimum ? FieldErrorCode.TOO_SHORT
                : FieldErrorCode.TOO_LONG;
    }
}
