package app.bughunt.platform.ratelimit;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.Ordered;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

/** Rate limits come from server configuration (docs/01-conventions.md section 10), not from the contract. */
@Configuration(proxyBeanMethods = false)
class RateLimitConfiguration {

    @Bean
    WebMvcConfigurer rateLimits(RateLimiter limiter,
            @Value("${bughunt.rate-limits.address.quota}") int quota,
            @Value("${bughunt.rate-limits.address.window-seconds}") int windowSeconds,
            @Value("${bughunt.rate-limits.account.quota}") int accountQuota,
            @Value("${bughunt.rate-limits.account.window-seconds}") int accountWindowSeconds,
            @Value("${bughunt.rate-limits.client-address-header:}") String clientAddressHeader) {
        RateLimitInterceptor interceptor = new RateLimitInterceptor(limiter,
                new RateLimitPolicy("address", quota, windowSeconds),
                new RateLimitPolicy("account", accountQuota, accountWindowSeconds), clientAddressHeader);
        return new WebMvcConfigurer() {
            @Override
            public void addInterceptors(InterceptorRegistry registry) {
                // Right after authentication: a refused or malformed request still counts against the caller.
                registry.addInterceptor(interceptor).addPathPatterns("/v1/**").order(Ordered.HIGHEST_PRECEDENCE + 5);
            }
        };
    }
}
