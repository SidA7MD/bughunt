package app.bughunt.appconfig;

import app.bughunt.platform.ApiException;
import app.bughunt.platform.ErrorCode;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.util.Set;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.HandlerInterceptor;

/**
 * Every operation requires {@code X-App-Platform} and {@code X-App-Version} (docs/01-conventions.md section 2).
 *
 * <p>Missing or malformed: 400 MALFORMED_REQUEST (a header never becomes a field error, see ProblemHandler). Below
 * the platform's minimum version: 426 APP_VERSION_UNSUPPORTED, so the application shows its update screen.
 */
class AppVersionGate implements HandlerInterceptor {

    static final String PLATFORM = "X-App-Platform";
    static final String VERSION = "X-App-Version";
    private static final Set<String> PLATFORMS = Set.of("ANDROID", "IOS", "WEB");

    private final AppProperties properties;

    AppVersionGate(AppProperties properties) {
        this.properties = properties;
    }

    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) {
        if (!(handler instanceof HandlerMethod)) {
            return true;
        }
        String platform = request.getHeader(PLATFORM);
        AppVersion version = AppVersion.tryParse(request.getHeader(VERSION));
        if (platform == null || !PLATFORMS.contains(platform) || version == null) {
            throw ApiException.of(ErrorCode.MALFORMED_REQUEST);
        }
        AppVersion minimum = AppVersion.parse(properties.minimumVersions().of(platform));
        if (version.compareTo(minimum) < 0) {
            throw ApiException.of(ErrorCode.APP_VERSION_UNSUPPORTED);
        }
        return true;
    }
}
