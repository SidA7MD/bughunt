package app.bughunt.identity.internal;

import app.bughunt.identity.Caller;
import app.bughunt.platform.ErrorCode;
import app.bughunt.platform.RequestAttributes;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.util.Optional;
import org.springframework.http.HttpHeaders;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.HandlerInterceptor;

/**
 * Reads the bearer token before anything else and remembers who calls, or why the token is refused. It never refuses
 * by itself: the rate limit must still count the request, and {@link AccessGuard} decides once the operation's rule
 * is known. Roles and status come from the database at every request, with the session still active.
 */
class Authentication implements HandlerInterceptor {

    static final String CALLER = Authentication.class.getName() + ".caller";
    static final String REFUSAL = Authentication.class.getName() + ".refusal";
    private static final String BEARER = "Bearer ";

    private final AccessTokens tokens;
    private final JdbcClient jdbc;

    Authentication(AccessTokens tokens, JdbcClient jdbc) {
        this.tokens = tokens;
        this.jdbc = jdbc;
    }

    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) {
        if (!(handler instanceof HandlerMethod)) {
            return true;
        }
        String header = request.getHeader(HttpHeaders.AUTHORIZATION);
        if (header == null) {
            return true;
        }
        if (!header.startsWith(BEARER)) {
            request.setAttribute(REFUSAL, ErrorCode.TOKEN_INVALID);
            return true;
        }
        AccessTokens.Verification verification = tokens.verify(header.substring(BEARER.length()).strip());
        switch (verification.outcome()) {
            case EXPIRED -> request.setAttribute(REFUSAL, ErrorCode.TOKEN_EXPIRED);
            case INVALID -> request.setAttribute(REFUSAL, ErrorCode.TOKEN_INVALID);
            case VALID -> activeCaller(verification).ifPresentOrElse(caller -> {
                request.setAttribute(CALLER, caller);
                request.setAttribute(RequestAttributes.RATE_LIMIT_ACCOUNT, caller.accountId().toString());
            }, () -> request.setAttribute(REFUSAL, ErrorCode.TOKEN_INVALID));
        }
        return true;
    }

    private Optional<Caller> activeCaller(AccessTokens.Verification token) {
        return jdbc.sql("""
                        SELECT a.roles, a.status
                        FROM identity.sessions s JOIN identity.accounts a ON a.id = s.account_id
                        WHERE s.id = :session AND s.account_id = :account AND s.revoked_at IS NULL
                        """)
                .param("session", token.sessionId())
                .param("account", token.accountId())
                .query((rs, row) -> new Caller(token.accountId(), token.sessionId(), Accounts.roles(rs.getArray("roles")),
                        "SUSPENDED".equals(rs.getString("status")), token.expiresAt()))
                .optional();
    }
}
