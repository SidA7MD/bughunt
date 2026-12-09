package app.bughunt.platform.ratelimit;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import app.bughunt.support.TestDatabase;
import app.bughunt.support.TestKeys;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/** docs/07-security.md API4: every limit answers 429 with Retry-After. Each test uses its own client address. */
@SpringBootTest(properties = {
        "bughunt.rate-limits.address.quota=3",
        "bughunt.rate-limits.address.window-seconds=60",
        "bughunt.rate-limits.client-address-header=CF-Connecting-IP"})
@AutoConfigureMockMvc
@Import({TestDatabase.class, RateLimitApiTest.FixedClock.class})
@ContextConfiguration(initializers = TestKeys.class)
class RateLimitApiTest {

    /** A fixed instant in the middle of a window: no test ever crosses a window boundary. */
    @TestConfiguration(proxyBeanMethods = false)
    static class FixedClock {

        @Bean
        @Primary
        Clock fixedClock() {
            return Clock.fixed(Instant.parse("2026-12-09T10:00:30Z"), ZoneOffset.UTC);
        }
    }

    @Autowired
    private MockMvc mvc;

    @Test
    void counts_down_then_refuses_with_rate_limited_and_retry_after() throws Exception {
        String client = address();
        mvc.perform(request(client)).andExpect(header().string("RateLimit-Policy", "\"address\";q=3;w=60"))
                .andExpect(header().string("RateLimit", org.hamcrest.Matchers.is("\"address\";r=2;t=30")));
        mvc.perform(request(client)).andExpect(status().isOk());
        mvc.perform(request(client))
                .andExpect(status().isOk())
                .andExpect(header().string("RateLimit", org.hamcrest.Matchers.startsWith("\"address\";r=0;t=")));

        mvc.perform(request(client))
                .andExpect(status().isTooManyRequests())
                .andExpect(jsonPath("$.code").value("RATE_LIMITED"))
                .andExpect(header().exists("Retry-After"))
                .andExpect(jsonPath("$.retryAfterSeconds").isNumber())
                .andExpect(header().string("RateLimit", org.hamcrest.Matchers.startsWith("\"address\";r=0;t=")));
    }

    @Test
    void counts_each_client_address_separately() throws Exception {
        String first = address();
        for (int i = 0; i < 3; i++) {
            mvc.perform(request(first)).andExpect(status().isOk());
        }
        mvc.perform(request(first)).andExpect(status().isTooManyRequests());

        mvc.perform(request(address())).andExpect(status().isOk());
    }

    @Test
    void counts_a_refused_request_too() throws Exception {
        String client = address();
        for (int i = 0; i < 3; i++) {
            mvc.perform(get("/v1/subjects").header("CF-Connecting-IP", client)).andExpect(status().isBadRequest());
        }
        mvc.perform(request(client)).andExpect(status().isTooManyRequests());
    }

    private static MockHttpServletRequestBuilder request(String client) {
        return get("/v1/subjects")
                .header("CF-Connecting-IP", client)
                .header("X-App-Platform", "WEB")
                .header("X-App-Version", "1.0.0");
    }

    private static String address() {
        return "203.0.113." + UUID.randomUUID();
    }
}
