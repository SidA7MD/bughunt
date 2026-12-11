package app.bughunt.appconfig;

import app.bughunt.admin.GameSettings;
import app.bughunt.admin.Settings;
import app.bughunt.identity.Access;
import app.bughunt.identity.Audience;
import app.bughunt.platform.PublicCache;
import jakarta.servlet.http.HttpServletRequest;
import java.util.List;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

/** {@code getAppConfig}: public configuration read at start-up, cached with {@code ETag}. */
@RestController
class AppConfigController {

    private final AppProperties properties;
    private final Settings settings;
    private final PublicCache cache;

    AppConfigController(AppProperties properties, Settings settings, PublicCache cache) {
        this.properties = properties;
        this.settings = settings;
        this.cache = cache;
    }

    @GetMapping("/v1/app/config")
    @Access(Audience.PUBLIC)
    ResponseEntity<byte[]> getAppConfig(HttpServletRequest request) {
        GameSettings current = settings.current();
        AppConfig config = new AppConfig(
                properties.minimumVersions(),
                properties.latestVersions(),
                properties.termsVersion(),
                properties.privacyPolicyUrl(),
                properties.termsUrl(),
                properties.supportEmail(),
                new AppLimits(
                        properties.maxMessageLength(),
                        properties.maxDiagnosisLength(),
                        current.turnLimit(),
                        current.diagnosisAttemptLimit(),
                        current.hintLimit(),
                        current.dailyHuntQuota(),
                        current.maxActiveHunts()),
                properties.supportedLanguages());
        return cache.respond(request, config);
    }

    /** {@code AppConfig} schema of the contract. */
    record AppConfig(
            AppProperties.Versions minimumVersions,
            AppProperties.Versions latestVersions,
            String termsVersion,
            String privacyPolicyUrl,
            String termsUrl,
            String supportEmail,
            AppLimits limits,
            List<String> supportedLanguages) {
    }

    /** {@code AppLimits} schema of the contract: S-01, S-02, S-03, S-05 and S-09 come from the settings table. */
    record AppLimits(
            int maxMessageLength,
            int maxDiagnosisLength,
            int turnLimit,
            int diagnosisAttemptLimit,
            int hintLimit,
            int dailyHuntQuota,
            int maxActiveHunts) {
    }
}
