package app.bughunt.platform;

/**
 * Stable business error codes, the only field of a {@code Problem} that clients interpret.
 *
 * <p>Mirror of {@code api/errors.yaml}, the source of truth: same codes, same order, same status, and the
 * catalogue meaning as the developer-facing {@code title}. {@code ErrorCodeCatalogueTest} fails the build
 * if the two drift apart. Add a code to the catalogue first, then here.
 */
public enum ErrorCode {

    VALIDATION_FAILED(400, "One or more fields are invalid; detail per field in `errors`."),
    MALFORMED_REQUEST(400, "Unreadable body: invalid JSON, wrong content type or malformed header."),
    IDEMPOTENCY_KEY_REQUIRED(400, "The operation requires the `Idempotency-Key` header."),
    AUTHENTICATION_REQUIRED(401, "No token supplied."),
    TOKEN_EXPIRED(401, "The access token has expired."),
    TOKEN_INVALID(401, "Token unreadable, badly signed, revoked or meant for another audience."),
    REFRESH_TOKEN_INVALID(401, "Refresh token unknown, expired or revoked."),
    REFRESH_TOKEN_REUSED(401, "An already used refresh token was presented: the whole session is revoked."),
    FORBIDDEN(403, "The account's roles do not allow this operation."),
    ACCOUNT_SUSPENDED(403, "The account is suspended."),
    BOT_CHECK_FAILED(403, "Turnstile token missing or invalid."),
    SELF_ROLE_CHANGE_FORBIDDEN(403, "An administrator cannot change their own roles or status."),
    NOT_FOUND(404, "The resource does not exist or belongs to another account. Both answer the same."),
    IDEMPOTENCY_REQUEST_IN_PROGRESS(409, "A request with the same key is still being processed."),
    HUNT_NOT_ACTIVE(409, "The hunt is resolved or expired; no further action is possible."),
    HUNT_VERSION_MISMATCH(409, "The hunt changed since the screen showed it (`huntVersion`)."),
    HUNT_BUSY(409, "A turn or diagnosis of this hunt is still being evaluated."),
    DIAGNOSIS_ALREADY_MATCHED(409, "The belief was already found; the hunt is in correction."),
    HINT_LIMIT_REACHED(409, "All hints of this hunt (S-03) are used."),
    HUNT_NOT_RESOLVED(409, "The debrief exists only after resolution."),
    ACTIVE_HUNT_LIMIT_REACHED(409, "The learner already has S-09 unresolved hunts."),
    TURN_ALREADY_FLAGGED(409, "This turn was already reported by this learner."),
    TURN_NOT_COMPLETED(409, "Only a completed reply can be reported."),
    CLASS_FULL(409, "The class reached its member limit (S-08)."),
    ALREADY_CLASS_MEMBER(409, "The learner is already a member of this class."),
    MISCONCEPTION_NOT_EDITABLE(409, "Only a DRAFT or REJECTED misconception can be changed, submitted or archived this way."),
    MISCONCEPTION_NOT_IN_REVIEW(409, "The misconception is not waiting for review."),
    VERSION_MISMATCH(412, "The resource changed since it was read (`If-Match`)."),
    IDEMPOTENCY_KEY_REUSED(422, "The same key was already used for a different request."),
    EMAIL_INVALID(422, "The address cannot receive a code (syntax, disposable domain, blocked)."),
    OTP_INVALID(422, "Wrong code. `remainingAttempts` gives the attempts left."),
    OTP_EXPIRED(422, "Code expired or request unknown."),
    OTP_ATTEMPTS_EXCEEDED(422, "Maximum attempts reached for this code."),
    TOPIC_NOT_AVAILABLE(422, "Unknown or inactive topic, or no published misconception for this language and difficulty."),
    MESSAGE_REJECTED(422, "The text was refused by the content policy (abuse, personal data, attempt to extract the hidden belief by injection)."),
    CLASS_JOIN_CODE_INVALID(422, "No open class has this join code."),
    MISCONCEPTION_INCOMPLETE(422, "Submission and trial hunts need correctConception, whyTempting, one symptom and one hint; `errors` lists what is missing."),
    SETTING_VALUE_INVALID(422, "A setting value is outside its bounds or inconsistent; detail in `errors`."),
    APP_VERSION_UNSUPPORTED(426, "Application version below the minimum."),
    PRECONDITION_REQUIRED(428, "The operation requires `If-Match`."),
    RATE_LIMITED(429, "Too many requests for this account, device or address."),
    OTP_RESEND_TOO_EARLY(429, "A code was sent recently to this address."),
    DAILY_HUNT_QUOTA_REACHED(429, "The learner started S-05 hunts today (UTC)."),
    DAILY_TURN_QUOTA_REACHED(429, "The learner sent S-07 turns today (UTC)."),
    INTERNAL_ERROR(500, "Unexpected server error. `traceId` finds the incident."),
    SERVICE_UNAVAILABLE(503, "Maintenance or a dependency (LLM provider, database) is unavailable.");

    private final int status;
    private final String title;

    ErrorCode(int status, String title) {
        this.status = status;
        this.title = title;
    }

    /** HTTP status of this code. */
    public int status() {
        return status;
    }

    /** Developer-facing summary, in English. Never shown to users, who see a translation of the code. */
    public String title() {
        return title;
    }

    /** Last segment of the problem {@code type} URI, for example {@code hunt-version-mismatch}. */
    public String slug() {
        return name().toLowerCase(java.util.Locale.ROOT).replace('_', '-');
    }
}
