package app.bughunt.platform.web;

import app.bughunt.platform.ApiException;
import app.bughunt.platform.ErrorCode;
import app.bughunt.platform.FieldErrorCode;
import app.bughunt.platform.FieldViolation;
import app.bughunt.platform.TraceIds;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.ConstraintViolation;
import java.net.URI;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.validation.FieldError;
import org.springframework.web.HttpMediaTypeNotSupportedException;
import org.springframework.web.HttpRequestMethodNotSupportedException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.MissingRequestHeaderException;
import org.springframework.web.bind.MissingServletRequestParameterException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.context.request.async.AsyncRequestNotUsableException;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.servlet.NoHandlerFoundException;
import org.springframework.web.servlet.resource.NoResourceFoundException;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.exc.MismatchedInputException;
import tools.jackson.databind.exc.UnrecognizedPropertyException;

/**
 * The one place where exceptions become RFC 9457 problems (docs/03-errors.md).
 *
 * <p>Every response carries {@code type}, {@code title}, {@code status}, {@code code} and {@code traceId}.
 * {@code detail} is never filled from an exception message: messages can hold learner text, personal data or
 * misconception content. Unexpected errors are logged with their trace id and answered as INTERNAL_ERROR.
 */
@RestControllerAdvice
class ProblemHandler {

    private static final Logger log = LoggerFactory.getLogger(ProblemHandler.class);
    private static final Pattern INSTANCE = Pattern.compile("^/[A-Za-z0-9/_.-]{0,499}$");
    private static final int DEPENDENCY_RETRY_SECONDS = 30;
    private static final Map<String, FieldErrorCode> CONSTRAINTS = Map.ofEntries(
            Map.entry("NotNull", FieldErrorCode.REQUIRED),
            Map.entry("NotBlank", FieldErrorCode.REQUIRED),
            Map.entry("NotEmpty", FieldErrorCode.REQUIRED),
            Map.entry("Pattern", FieldErrorCode.PATTERN),
            Map.entry("Email", FieldErrorCode.INVALID_FORMAT),
            Map.entry("Min", FieldErrorCode.OUT_OF_RANGE),
            Map.entry("Max", FieldErrorCode.OUT_OF_RANGE),
            Map.entry("Positive", FieldErrorCode.OUT_OF_RANGE),
            Map.entry("PositiveOrZero", FieldErrorCode.OUT_OF_RANGE));

    private final String typeBase;

    ProblemHandler(@Value("${bughunt.problems.type-base-uri}") String typeBase) {
        this.typeBase = typeBase.endsWith("/") ? typeBase : typeBase + "/";
    }

    @ExceptionHandler(ApiException.class)
    ResponseEntity<ProblemDetail> business(ApiException e, HttpServletRequest request) {
        return problem(e.code(), request, e.errors(), e.remainingAttempts(), e.retryAfterSeconds());
    }

    @ExceptionHandler(HttpMessageNotReadableException.class)
    ResponseEntity<ProblemDetail> unreadable(HttpMessageNotReadableException e, HttpServletRequest request) {
        if (e.getCause() instanceof UnrecognizedPropertyException unknown) {
            return invalid(request, new FieldViolation(path(unknown), FieldErrorCode.NOT_ALLOWED));
        }
        if (e.getCause() instanceof MismatchedInputException mismatch && !mismatch.getPath().isEmpty()) {
            return invalid(request, new FieldViolation(path(mismatch), FieldErrorCode.INVALID_FORMAT));
        }
        return problem(ErrorCode.MALFORMED_REQUEST, request, List.of(), null, null);
    }

    @ExceptionHandler(MethodArgumentNotValidException.class)
    ResponseEntity<ProblemDetail> invalidBody(MethodArgumentNotValidException e, HttpServletRequest request) {
        List<FieldViolation> errors = new ArrayList<>();
        for (FieldError error : e.getBindingResult().getFieldErrors()) {
            errors.add(new FieldViolation(error.getField(), fieldCode(error)));
        }
        return problem(ErrorCode.VALIDATION_FAILED, request, errors, null, null);
    }

    /**
     * Headers never become field errors: a name such as {@code X-App-Platform} breaks the contract's
     * {@code FieldError.field} pattern. Two headers have their own catalogue code; any other is a client bug.
     */
    @ExceptionHandler(MissingRequestHeaderException.class)
    ResponseEntity<ProblemDetail> missingHeader(MissingRequestHeaderException e, HttpServletRequest request) {
        ErrorCode code;
        if ("Idempotency-Key".equalsIgnoreCase(e.getHeaderName())) {
            code = ErrorCode.IDEMPOTENCY_KEY_REQUIRED;
        } else if (HttpHeaders.IF_MATCH.equalsIgnoreCase(e.getHeaderName())) {
            code = ErrorCode.PRECONDITION_REQUIRED;
        } else {
            code = ErrorCode.MALFORMED_REQUEST;
        }
        return problem(code, request, List.of(), null, null);
    }

    @ExceptionHandler(MissingServletRequestParameterException.class)
    ResponseEntity<ProblemDetail> missingParameter(MissingServletRequestParameterException e,
            HttpServletRequest request) {
        return invalid(request, new FieldViolation(e.getParameterName(), FieldErrorCode.REQUIRED));
    }

    @ExceptionHandler(MethodArgumentTypeMismatchException.class)
    ResponseEntity<ProblemDetail> typeMismatch(MethodArgumentTypeMismatchException e, HttpServletRequest request) {
        if (e.getParameter().hasParameterAnnotation(RequestHeader.class)) {
            return problem(ErrorCode.MALFORMED_REQUEST, request, List.of(), null, null);
        }
        return invalid(request, new FieldViolation(e.getName(), FieldErrorCode.INVALID_FORMAT));
    }

    @ExceptionHandler(HttpMediaTypeNotSupportedException.class)
    ResponseEntity<ProblemDetail> mediaType(HttpMediaTypeNotSupportedException e, HttpServletRequest request) {
        return problem(ErrorCode.MALFORMED_REQUEST, request, List.of(), null, null);
    }

    /**
     * No such operation. A known path with another method is also NOT_FOUND: the contract has no 405, and every
     * error must carry a catalogue code.
     */
    @ExceptionHandler({NoResourceFoundException.class, NoHandlerFoundException.class,
            HttpRequestMethodNotSupportedException.class})
    ResponseEntity<ProblemDetail> notFound(Exception e, HttpServletRequest request) {
        return problem(ErrorCode.NOT_FOUND, request, List.of(), null, null);
    }

    /** The database is down or unreachable: a dependency outage, not a bug (docs/03-errors.md, 503). */
    @ExceptionHandler(DataAccessResourceFailureException.class)
    ResponseEntity<ProblemDetail> databaseUnavailable(DataAccessResourceFailureException e,
            HttpServletRequest request) {
        log.error("Database unavailable, traceId={}", TraceIds.of(request), MessageFreeThrowable.of(e));
        return problem(ErrorCode.SERVICE_UNAVAILABLE, request, List.of(), null, DEPENDENCY_RETRY_SECONDS);
    }

    /**
     * The client hung up, typically a closed event stream: there is no one to answer and nothing went wrong. Writing a
     * problem into the closed {@code text/event-stream} response would fail.
     */
    @ExceptionHandler(AsyncRequestNotUsableException.class)
    void clientGone(AsyncRequestNotUsableException e) {
        log.debug("Client disconnected before the response ended");
    }

    @ExceptionHandler(Exception.class)
    ResponseEntity<ProblemDetail> unexpected(Exception e, HttpServletRequest request) {
        log.error("Unexpected error, traceId={}", TraceIds.of(request), MessageFreeThrowable.of(e));
        return problem(ErrorCode.INTERNAL_ERROR, request, List.of(), null, null);
    }

    private ResponseEntity<ProblemDetail> invalid(HttpServletRequest request, FieldViolation violation) {
        return problem(ErrorCode.VALIDATION_FAILED, request, List.of(violation), null, null);
    }

    private ResponseEntity<ProblemDetail> problem(ErrorCode code, HttpServletRequest request,
            List<FieldViolation> errors, Integer remainingAttempts, Integer retryAfterSeconds) {
        ProblemDetail body = ProblemDetail.forStatus(code.status());
        body.setType(URI.create(typeBase + code.slug()));
        body.setTitle(code.title());
        String path = request.getRequestURI();
        if (path != null && INSTANCE.matcher(path).matches()) {
            body.setInstance(URI.create(path));
        }
        body.setProperty("code", code.name());
        body.setProperty("traceId", TraceIds.of(request));
        if (!errors.isEmpty()) {
            body.setProperty("errors", errors);
        }
        if (remainingAttempts != null) {
            body.setProperty("remainingAttempts", remainingAttempts);
        }
        var response = ResponseEntity.status(code.status())
                .contentType(MediaType.APPLICATION_PROBLEM_JSON)
                .cacheControl(CacheControl.noStore());
        if (retryAfterSeconds != null) {
            body.setProperty("retryAfterSeconds", retryAfterSeconds);
            response.header(HttpHeaders.RETRY_AFTER, Integer.toString(retryAfterSeconds));
        }
        return response.body(body);
    }

    private static FieldErrorCode fieldCode(FieldError error) {
        if ("Size".equals(error.getCode()) || "Length".equals(error.getCode())) {
            return sizeCode(error);
        }
        return CONSTRAINTS.getOrDefault(error.getCode(), FieldErrorCode.INVALID_FORMAT);
    }

    private static FieldErrorCode sizeCode(FieldError error) {
        if (error.contains(ConstraintViolation.class)) {
            Object min = error.unwrap(ConstraintViolation.class).getConstraintDescriptor().getAttributes().get("min");
            Object value = error.getRejectedValue();
            int length = value instanceof CharSequence text ? text.length()
                    : value instanceof java.util.Collection<?> items ? items.size() : -1;
            if (min instanceof Integer minimum && length >= 0 && length < minimum) {
                return FieldErrorCode.TOO_SHORT;
            }
        }
        return FieldErrorCode.TOO_LONG;
    }

    /** JSON path such as {@code hints[1].text}, built from Jackson's reference chain. */
    private static String path(JacksonException e) {
        StringBuilder path = new StringBuilder();
        for (JacksonException.Reference reference : e.getPath()) {
            if (reference.getPropertyName() != null) {
                if (!path.isEmpty()) {
                    path.append('.');
                }
                path.append(reference.getPropertyName());
            } else if (reference.getIndex() >= 0) {
                path.append('[').append(reference.getIndex()).append(']');
            }
        }
        return path.isEmpty() ? "body" : path.toString();
    }
}
