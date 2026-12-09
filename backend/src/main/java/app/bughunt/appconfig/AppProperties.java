package app.bughunt.appconfig;

import java.util.List;
import java.util.Objects;
import java.util.regex.Pattern;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * The parts of {@code AppConfig} that belong to server configuration, not to the settings table: versions,
 * legal links, support contact, text lengths and languages. Checked at start-up so a bad value never reaches a client.
 */
@ConfigurationProperties("bughunt.app")
record AppProperties(
        Versions minimumVersions,
        Versions latestVersions,
        String termsVersion,
        String privacyPolicyUrl,
        String termsUrl,
        String supportEmail,
        int maxMessageLength,
        int maxDiagnosisLength,
        List<String> supportedLanguages) {

    private static final Pattern DATE = Pattern.compile("^\\d{4}-\\d{2}-\\d{2}$");
    private static final Pattern HTTPS = Pattern.compile("^https://[^\\s]{1,192}$");
    private static final List<String> LANGUAGES = List.of("ar", "fr", "en");

    AppProperties {
        Objects.requireNonNull(minimumVersions, "minimumVersions");
        Objects.requireNonNull(latestVersions, "latestVersions");
        require(termsVersion != null && DATE.matcher(termsVersion).matches(), "termsVersion");
        require(privacyPolicyUrl != null && HTTPS.matcher(privacyPolicyUrl).matches(), "privacyPolicyUrl");
        require(termsUrl != null && HTTPS.matcher(termsUrl).matches(), "termsUrl");
        require(supportEmail != null && supportEmail.matches("^[^@\\s]{1,64}@[^@\\s]{1,189}$"), "supportEmail");
        require(maxMessageLength >= 1 && maxMessageLength <= 4000, "maxMessageLength");
        require(maxDiagnosisLength >= 1 && maxDiagnosisLength <= 1000, "maxDiagnosisLength");
        require(supportedLanguages != null && !supportedLanguages.isEmpty()
                && LANGUAGES.containsAll(supportedLanguages)
                && supportedLanguages.stream().distinct().count() == supportedLanguages.size(), "supportedLanguages");
        supportedLanguages = List.copyOf(supportedLanguages);
    }

    private static void require(boolean valid, String property) {
        if (!valid) {
            throw new IllegalArgumentException("Invalid bughunt.app." + property);
        }
    }

    /** Semantic version per platform, as {@code VersionMap} in the contract. */
    record Versions(String android, String ios, String web) {

        Versions {
            AppVersion.parse(android);
            AppVersion.parse(ios);
            AppVersion.parse(web);
        }

        String of(String platform) {
            return switch (platform) {
                case "ANDROID" -> android;
                case "IOS" -> ios;
                case "WEB" -> web;
                default -> throw new IllegalArgumentException("Unknown platform");
            };
        }
    }
}
