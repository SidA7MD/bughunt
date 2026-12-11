package app.bughunt.support;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.ContextConfiguration;

/**
 * The whole application against a real PostgreSQL, with a scripted AI provider ({@link ScriptedLlm}): no test ever
 * calls the network. The rate limit is raised so tests never hit it by accident; {@code RateLimitApiTest} lowers it on
 * purpose.
 */
@Target(ElementType.TYPE)
@Retention(RetentionPolicy.RUNTIME)
@SpringBootTest(properties = {
        "bughunt.rate-limits.address.quota=100000",
        "bughunt.rate-limits.account.quota=100000"})
@AutoConfigureMockMvc
@Import({TestDatabase.class, ScriptedLlm.Config.class})
@ContextConfiguration(initializers = TestKeys.class)
public @interface IntegrationTest {
}
