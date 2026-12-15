package app.bughunt.identity.internal;

import app.bughunt.identity.Access;
import app.bughunt.identity.AccessIdentity;
import app.bughunt.identity.Audience;
import app.bughunt.identity.Caller;
import app.bughunt.identity.Role;
import app.bughunt.platform.ApiException;
import app.bughunt.platform.ErrorCode;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.util.Arrays;
import java.util.List;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.HandlerInterceptor;

/**
 * Applies the {@link Access} rule of the operation (docs/07-security.md, API5). An API handler without a rule is a
 * bug: it is refused rather than served.
 */
class AccessGuard implements HandlerInterceptor {

    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) {
        if (!(handler instanceof HandlerMethod method)) {
            return true;
        }
        Access access = method.getMethodAnnotation(Access.class);
        if (access == null) {
            throw new IllegalStateException("API handler without an @Access rule: " + method.getShortLogMessage());
        }
        List<Audience> audience = Arrays.asList(access.value());
        boolean adminRoute = Boolean.TRUE.equals(request.getAttribute(AdminHost.ROUTE));
        if (adminRoute != audience.equals(List.of(Audience.ADMIN))) {
            throw new IllegalStateException("ADMIN operations live under /v1/admin and only there, with ADMIN alone: "
                    + method.getShortLogMessage());
        }
        if (adminRoute && !(request.getAttribute(AdminHost.IDENTITY) instanceof AccessIdentity)) {
            throw (ApiException) request.getAttribute(AdminHost.REFUSAL);
        }
        if (audience.contains(Audience.PUBLIC)) {
            return true;
        }
        if (!(request.getAttribute(Authentication.CALLER) instanceof Caller caller)) {
            if (request.getAttribute(Authentication.REFUSAL) instanceof ErrorCode refusal) {
                throw ApiException.of(refusal);
            }
            throw ApiException.of(ErrorCode.AUTHENTICATION_REQUIRED);
        }
        if (caller.suspended() && !access.allowSuspended()) {
            throw ApiException.of(ErrorCode.ACCOUNT_SUSPENDED);
        }
        if (!audience.contains(Audience.ANY) && audience.stream().noneMatch(a -> hasRole(caller, a))) {
            throw ApiException.of(ErrorCode.FORBIDDEN);
        }
        return true;
    }

    private static boolean hasRole(Caller caller, Audience audience) {
        return switch (audience) {
            case LEARNER -> caller.has(Role.LEARNER);
            case INSTRUCTOR -> caller.has(Role.INSTRUCTOR);
            case ADMIN -> caller.has(Role.ADMIN);
            case PUBLIC, ANY -> true;
        };
    }
}
