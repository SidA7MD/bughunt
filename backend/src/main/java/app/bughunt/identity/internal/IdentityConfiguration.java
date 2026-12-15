package app.bughunt.identity.internal;

import app.bughunt.identity.AccessIdentity;
import app.bughunt.identity.Caller;
import app.bughunt.platform.ApiException;
import app.bughunt.platform.ErrorCode;
import java.util.List;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.MethodParameter;
import org.springframework.core.Ordered;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.web.bind.support.WebDataBinderFactory;
import org.springframework.web.context.request.NativeWebRequest;
import org.springframework.web.context.request.RequestAttributes;
import org.springframework.web.method.support.HandlerMethodArgumentResolver;
import org.springframework.web.method.support.ModelAndViewContainer;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

/**
 * Order on every {@code /v1} call: administration host and Access token on {@code /v1/admin/*} (404 on another
 * host, otherwise never refuses), authentication (never refuses), rate limit, application version, access rule.
 */
@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties({AuthProperties.class, AdminAccessProperties.class})
class IdentityConfiguration {

    @Bean
    WebMvcConfigurer identityWeb(AccessTokens tokens, JdbcClient jdbc, AdminAccessProperties admin,
            CloudflareAccess access) {
        AdminHost adminHost = new AdminHost(admin, access);
        Authentication authentication = new Authentication(tokens, jdbc);
        AccessGuard guard = new AccessGuard();
        return new WebMvcConfigurer() {
            @Override
            public void addInterceptors(InterceptorRegistry registry) {
                // Registered first: equal orders keep the registration order.
                registry.addInterceptor(adminHost).addPathPatterns("/v1/admin/**").order(Ordered.HIGHEST_PRECEDENCE);
                registry.addInterceptor(authentication).addPathPatterns("/v1/**").order(Ordered.HIGHEST_PRECEDENCE);
                registry.addInterceptor(guard).addPathPatterns("/v1/**").order(Ordered.HIGHEST_PRECEDENCE + 20);
            }

            @Override
            public void addArgumentResolvers(List<HandlerMethodArgumentResolver> resolvers) {
                resolvers.add(new CallerResolver());
                resolvers.add(new AccessIdentityResolver());
            }
        };
    }

    /** A {@link Caller} parameter: the account checked by the access guard. */
    private static final class CallerResolver implements HandlerMethodArgumentResolver {

        @Override
        public boolean supportsParameter(MethodParameter parameter) {
            return Caller.class.equals(parameter.getParameterType());
        }

        @Override
        public Object resolveArgument(MethodParameter parameter, ModelAndViewContainer container,
                NativeWebRequest request, WebDataBinderFactory binders) {
            Object caller = request.getAttribute(Authentication.CALLER, RequestAttributes.SCOPE_REQUEST);
            if (caller == null) {
                throw ApiException.of(ErrorCode.AUTHENTICATION_REQUIRED);
            }
            return caller;
        }
    }

    /** An {@link AccessIdentity} parameter: the Access token checked by the access guard on {@code /v1/admin/*}. */
    private static final class AccessIdentityResolver implements HandlerMethodArgumentResolver {

        @Override
        public boolean supportsParameter(MethodParameter parameter) {
            return AccessIdentity.class.equals(parameter.getParameterType());
        }

        @Override
        public Object resolveArgument(MethodParameter parameter, ModelAndViewContainer container,
                NativeWebRequest request, WebDataBinderFactory binders) {
            Object identity = request.getAttribute(AdminHost.IDENTITY, RequestAttributes.SCOPE_REQUEST);
            if (identity == null) {
                throw new IllegalStateException("AccessIdentity is only available on /v1/admin/* handlers");
            }
            return identity;
        }
    }
}
