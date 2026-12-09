package app.bughunt.platform;

import java.util.List;
import java.util.Objects;

/**
 * A business refusal, turned into a {@code Problem} by the single exception handler (docs/03-errors.md section 5).
 * No controller builds an error response itself.
 *
 * <p>It carries a code and structured extensions only, never free text: a message here could reach a log line
 * and must never hold personal data or misconception content.
 */
public class ApiException extends RuntimeException {

    private final ErrorCode code;
    private final List<FieldViolation> errors;
    private final Integer remainingAttempts;
    private final Integer retryAfterSeconds;

    private ApiException(ErrorCode code, List<FieldViolation> errors, Integer remainingAttempts,
            Integer retryAfterSeconds) {
        super(code.name(), null, false, false);
        this.code = Objects.requireNonNull(code, "code");
        this.errors = List.copyOf(errors);
        this.remainingAttempts = remainingAttempts;
        this.retryAfterSeconds = retryAfterSeconds;
    }

    public static ApiException of(ErrorCode code) {
        return new ApiException(code, List.of(), null, null);
    }

    /** For VALIDATION_FAILED, MISCONCEPTION_INCOMPLETE and SETTING_VALUE_INVALID. */
    public static ApiException withErrors(ErrorCode code, List<FieldViolation> errors) {
        return new ApiException(code, errors, null, null);
    }

    /** For OTP_INVALID. */
    public static ApiException withRemainingAttempts(ErrorCode code, int remainingAttempts) {
        return new ApiException(code, List.of(), remainingAttempts, null);
    }

    /** For 429, 503 and IDEMPOTENCY_REQUEST_IN_PROGRESS: also sent as the {@code Retry-After} header. */
    public static ApiException withRetryAfter(ErrorCode code, int retryAfterSeconds) {
        return new ApiException(code, List.of(), null, retryAfterSeconds);
    }

    public ErrorCode code() {
        return code;
    }

    public List<FieldViolation> errors() {
        return errors;
    }

    public Integer remainingAttempts() {
        return remainingAttempts;
    }

    public Integer retryAfterSeconds() {
        return retryAfterSeconds;
    }
}
