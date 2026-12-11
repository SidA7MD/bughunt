package app.bughunt.engine;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import tools.jackson.databind.json.JsonMapper;

/** Chooses the provider adapter from {@code bughunt.llm.provider} (ADR 0014: {@code gemini} first). */
@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(LlmProperties.class)
class EngineConfiguration {

    @Bean
    LlmClient llmClient(LlmProperties properties, JsonMapper json) {
        return switch (properties.provider()) {
            case "gemini" -> new GeminiClient(properties, json);
            default -> throw new IllegalStateException("Unknown bughunt.llm.provider: " + properties.provider());
        };
    }
}
