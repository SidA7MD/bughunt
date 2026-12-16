package app.bughunt.platform;

import jakarta.servlet.http.HttpServletRequest;
import java.util.Optional;
import java.util.HexFormat;
import java.util.concurrent.ThreadLocalRandom;
import java.util.regex.Pattern;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

/**
 * Trace id of the current request: 32 lower-case hex characters, as {@code Problem.traceId} requires.
 *
 * <p>Taken from a valid W3C {@code traceparent} header when the caller sends one, otherwise generated once per
 * request and kept on it, so every error of the request carries the same id. The OpenTelemetry setup of the
 * observability work replaces this source with the active span's trace id.
 */
public final class TraceIds {

    private static final String ATTRIBUTE = TraceIds.class.getName();
    private static final Pattern TRACEPARENT = Pattern.compile("^[0-9a-f]{2}-([0-9a-f]{32})-[0-9a-f]{16}-[0-9a-f]{2}$");
    private static final String INVALID = "0".repeat(32);

    private TraceIds() {
    }

    /** Trace id of the request being served on this thread, as written in the audit. */
    public static Optional<String> current() {
        return RequestContextHolder.getRequestAttributes() instanceof ServletRequestAttributes attributes
                ? Optional.of(of(attributes.getRequest()))
                : Optional.empty();
    }

    public static String of(HttpServletRequest request) {
        if (request.getAttribute(ATTRIBUTE) instanceof String existing) {
            return existing;
        }
        String id = fromTraceparent(request.getHeader("traceparent"));
        if (id == null) {
            byte[] bytes = new byte[16];
            ThreadLocalRandom.current().nextBytes(bytes);
            id = HexFormat.of().formatHex(bytes);
        }
        request.setAttribute(ATTRIBUTE, id);
        return id;
    }

    private static String fromTraceparent(String header) {
        if (header == null) {
            return null;
        }
        var matcher = TRACEPARENT.matcher(header.trim());
        if (!matcher.matches() || INVALID.equals(matcher.group(1))) {
            return null;
        }
        return matcher.group(1);
    }
}
