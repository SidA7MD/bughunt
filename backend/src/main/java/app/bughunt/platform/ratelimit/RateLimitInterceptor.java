package app.bughunt.platform.ratelimit;

import app.bughunt.platform.ApiException;
import app.bughunt.platform.ErrorCode;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.HandlerInterceptor;

/**
 * Counts every API operation and announces the policy on the response ({@code RateLimit-Policy}, {@code RateLimit}).
 * Over the quota: 429 RATE_LIMITED with {@code Retry-After}.
 *
 * <p>Phase 1 operations are public, so the subject is the client address. The address comes from the header set by
 * the edge when one is configured ({@code CF-Connecting-IP} behind the tunnel, ADR 0011), otherwise from the socket.
 */
class RateLimitInterceptor implements HandlerInterceptor {

    private final RateLimiter limiter;
    private final RateLimitPolicy addressPolicy;
    private final String clientAddressHeader;

    RateLimitInterceptor(RateLimiter limiter, RateLimitPolicy addressPolicy, String clientAddressHeader) {
        this.limiter = limiter;
        this.addressPolicy = addressPolicy;
        this.clientAddressHeader = clientAddressHeader;
    }

    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) {
        if (!(handler instanceof HandlerMethod)) {
            return true;
        }
        RateLimiter.Decision decision = limiter.consume(addressPolicy, clientAddress(request));
        response.setHeader("RateLimit-Policy", decision.policyHeader());
        response.setHeader("RateLimit", decision.limitHeader());
        if (!decision.allowed()) {
            throw ApiException.withRetryAfter(ErrorCode.RATE_LIMITED, decision.resetSeconds());
        }
        return true;
    }

    private String clientAddress(HttpServletRequest request) {
        if (clientAddressHeader != null && !clientAddressHeader.isBlank()) {
            String forwarded = request.getHeader(clientAddressHeader);
            if (forwarded != null && !forwarded.isBlank()) {
                return forwarded.strip();
            }
        }
        return request.getRemoteAddr();
    }
}
