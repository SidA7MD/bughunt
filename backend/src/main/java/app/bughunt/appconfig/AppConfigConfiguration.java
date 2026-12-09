package app.bughunt.appconfig;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.Ordered;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(AppProperties.class)
class AppConfigConfiguration {

    @Bean
    WebMvcConfigurer appVersionGate(AppProperties properties) {
        AppVersionGate gate = new AppVersionGate(properties);
        return new WebMvcConfigurer() {
            @Override
            public void addInterceptors(InterceptorRegistry registry) {
                // After the rate limit, before any operation.
                registry.addInterceptor(gate).addPathPatterns("/v1/**").order(Ordered.HIGHEST_PRECEDENCE + 10);
            }
        };
    }
}
