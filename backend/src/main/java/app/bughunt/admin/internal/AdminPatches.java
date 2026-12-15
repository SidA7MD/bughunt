package app.bughunt.admin.internal;

import app.bughunt.platform.ApiException;
import app.bughunt.platform.ErrorCode;
import app.bughunt.platform.FieldErrorCode;
import app.bughunt.platform.FieldViolation;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import tools.jackson.databind.JsonNode;

/** What the administration patches share: the {@code If-Match} version and the audited {@code reason}. */
final class AdminPatches {

    static final String REASON = "reason";
    private static final Pattern ETAG = Pattern.compile("^\"([0-9]{1,18})\"$");
    private static final Pattern TEXT = Pattern.compile("^[^\u0000-\u0008\u000B\u000C\u000E-\u001F\u007F]*$");

    private AdminPatches() {
    }

    /** The version named by a strong {@code If-Match}; anything else is MALFORMED_REQUEST. */
    static long version(String ifMatch) {
        Matcher version = ETAG.matcher(ifMatch.strip());
        if (!version.matches()) {
            throw ApiException.of(ErrorCode.MALFORMED_REQUEST);
        }
        return Long.parseLong(version.group(1));
    }

    /** A JSON object, or MALFORMED_REQUEST. */
    static void requireObject(JsonNode patch) {
        if (!patch.isObject()) {
            throw ApiException.of(ErrorCode.MALFORMED_REQUEST);
        }
    }

    /** The reason of the patch (5 to 500 characters, no control character), or null with its error added. */
    static String reason(JsonNode patch, List<FieldViolation> errors) {
        JsonNode value = patch.get(REASON);
        FieldErrorCode error;
        if (value == null || value.isNull()) {
            error = FieldErrorCode.REQUIRED;
        } else if (!value.isString()) {
            error = FieldErrorCode.INVALID_FORMAT;
        } else if (value.asString().length() < 5) {
            error = FieldErrorCode.TOO_SHORT;
        } else if (value.asString().length() > 500) {
            error = FieldErrorCode.TOO_LONG;
        } else if (!TEXT.matcher(value.asString()).matches()) {
            error = FieldErrorCode.PATTERN;
        } else {
            return value.asString();
        }
        errors.add(new FieldViolation(REASON, error));
        return null;
    }

    static void failIfAny(List<FieldViolation> errors) {
        if (!errors.isEmpty()) {
            throw ApiException.withErrors(ErrorCode.VALIDATION_FAILED, errors);
        }
    }
}
