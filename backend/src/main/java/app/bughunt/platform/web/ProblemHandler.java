package app.bughunt.platform.web;

import app.bughunt.platform.ApiException;
import app.bughunt.platform.ErrorCode;
import app.bughunt.platform.FieldErrorCode;
import app.bughunt.platform.FieldViolation;
import jakarta.servlet.http.HttpServletRequest;
import java.net.URI;
import java.util.List;
import java.util.regex.Pattern;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.HttpRequestMethodNotSupportedException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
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

    /**
     * No such operation. A known path with another method is also NOT_FOUND: the contract has no 405, and every
     * error must carry a catalogue code.
     */
    @ExceptionHandler({NoResourceFoundException.class, NoHandlerFoundException.class,
            HttpRequestMethodNotSupportedException.class})
    ResponseEntity<ProblemDetail> notFound(Exception e, HttpServletRequest request) {
        return problem(ErrorCode.NOT_FOUND, request, List.of(), null, null);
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
        var response = ResponseEntity.status(code.status()).contentType(MediaType.APPLICATION_PROBLEM_JSON);
        if (retryAfterSeconds != null) {
            body.setProperty("retryAfterSeconds", retryAfterSeconds);
            response.header(HttpHeaders.RETRY_AFTER, Integer.toString(retryAfterSeconds));
        }
        return response.body(body);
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
