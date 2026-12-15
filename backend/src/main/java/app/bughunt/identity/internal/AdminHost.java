package app.bughunt.identity.internal;

import app.bughunt.identity.AccessIdentity;
import app.bughunt.platform.ApiException;
import app.bughunt.platform.ErrorCode;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.util.Locale;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.HandlerInterceptor;

/**
 * First check on {@code /v1/admin/*} (ADR 0007). On any host but the administration host the route does not exist:
 * 404 at once. On the administration host it checks the Cloudflare Access token and remembers who it names, or why
 * it is refused; like {@link Authentication} it never refuses by itself, so the rate limit still counts the request
 * and {@link AccessGuard} decides.
 */
class AdminHost implements HandlerInterceptor {

    static final String ROUTE = AdminHost.class.getName() + ".route";
    static final String IDENTITY = AdminHost.class.getName() + ".identity";
    static final String REFUSAL = AdminHost.class.getName() + ".refusal";
    static final String HEADER = "Cf-Access-Jwt-Assertion";
    private static final int KEYS_RETRY_SECONDS = 30;

    private final AdminAccessProperties properties;
    private final CloudflareAccess access;

    AdminHost(AdminAccessProperties properties, CloudflareAccess access) {
        this.properties = properties;
        this.access = access;
    }

    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) {
        if (!(handler instanceof HandlerMethod)) {
            return true;
        }
        String host = request.getServerName();
        if (host == null || !properties.host().equals(host.toLowerCase(Locale.ROOT))) {
            throw ApiException.of(ErrorCode.NOT_FOUND);
        }
        request.setAttribute(ROUTE, Boolean.TRUE);
        String token = request.getHeader(HEADER);
        if (token == null || token.isBlank()) {
            request.setAttribute(REFUSAL, ApiException.of(ErrorCode.AUTHENTICATION_REQUIRED));
            return true;
        }
        CloudflareAccess.Verification verification = access.verify(token.strip());
        switch (verification.outcome()) {
            case VALID -> request.setAttribute(IDENTITY, new AccessIdentity(verification.email()));
            case INVALID -> request.setAttribute(REFUSAL, ApiException.of(ErrorCode.TOKEN_INVALID));
            case UNAVAILABLE -> request.setAttribute(REFUSAL,
                    ApiException.withRetryAfter(ErrorCode.SERVICE_UNAVAILABLE, KEYS_RETRY_SECONDS));
        }
        return true;
    }
}
