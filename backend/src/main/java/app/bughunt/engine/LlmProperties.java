package app.bughunt.engine;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Provider settings (ADR 0012, ADR 0014). The key and the model codes come from the environment or the local
 * {@code .env}, never from the repository.
 */
@ConfigurationProperties("bughunt.llm")
record LlmProperties(
        String provider,
        String apiKey,
        String studentModel,
        String judgeModel,
        String guardModel,
        String baseUrl,
        Duration timeout,
        int retries,
        Duration retryBackoff,
        int breakerFailures,
        Duration breakerOpen,
        Duration stubLatency) {

    boolean hasKeyAndModels() {
        return present(apiKey) && present(studentModel) && present(judgeModel) && present(guardModel);
    }

    String model(LlmClient.Model model) {
        return switch (model) {
            case STUDENT -> studentModel;
            case JUDGE -> judgeModel;
            case GUARD -> guardModel;
        };
    }

    private static boolean present(String value) {
        return value != null && !value.isBlank();
    }

    /** Never prints the key. */
    @Override
    public String toString() {
        return "LlmProperties[provider=" + provider + ", studentModel=" + studentModel + ", judgeModel=" + judgeModel
                + ", guardModel=" + guardModel + "]";
    }
}
