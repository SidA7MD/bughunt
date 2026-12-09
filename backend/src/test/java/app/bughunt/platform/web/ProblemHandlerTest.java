package app.bughunt.platform.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.hasKey;
import static org.hamcrest.Matchers.matchesPattern;
import static org.hamcrest.Matchers.not;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import app.bughunt.platform.ApiException;
import app.bughunt.platform.ErrorCode;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

/**
 * Every error is an RFC 9457 problem with a catalogue code and a trace id (docs/03-errors.md). The probe
 * controller exists only in tests: phase 1 has no operation with a request body yet.
 */
@WebMvcTest(controllers = ProblemHandlerTest.ProbeController.class)
@Import(ProblemHandlerTest.ProbeController.class)
@ExtendWith(OutputCaptureExtension.class)
class ProblemHandlerTest {

    private static final String SECRET = "Writing b = a creates an independent copy";

    @Autowired
    private MockMvc mvc;

    @Test
    void refuses_an_unknown_field_with_validation_failed_and_not_allowed() throws Exception {
        send("{\"huntVersion\": 9, \"message\": \"Hi\", \"hintLevel\": 2}")
                .andExpect(problem(400, "VALIDATION_FAILED"))
                .andExpect(jsonPath("$.errors[0].field").value("hintLevel"))
                .andExpect(jsonPath("$.errors[0].code").value("NOT_ALLOWED"));
    }

    @Test
    void answers_malformed_request_to_unreadable_json() throws Exception {
        send("{\"huntVersion\": 9,").andExpect(problem(400, "MALFORMED_REQUEST"));
    }

    @Test
    void answers_invalid_format_to_a_wrong_type() throws Exception {
        send("{\"huntVersion\": \"nine\", \"message\": \"Hi\"}")
                .andExpect(problem(400, "VALIDATION_FAILED"))
                .andExpect(jsonPath("$.errors[0].field").value("huntVersion"))
                .andExpect(jsonPath("$.errors[0].code").value("INVALID_FORMAT"));
    }

    @Test
    void turns_a_business_refusal_into_its_code_and_status() throws Exception {
        mvc.perform(get("/probe/refusal"))
                .andExpect(problem(409, "HUNT_VERSION_MISMATCH"))
                .andExpect(jsonPath("$.type").value("https://api.bughunt.app/problems/hunt-version-mismatch"))
                .andExpect(jsonPath("$.instance").value("/probe/refusal"));
    }

    @Test
    void sends_retry_after_with_a_quota_refusal() throws Exception {
        mvc.perform(get("/probe/quota"))
                .andExpect(problem(429, "DAILY_TURN_QUOTA_REACHED"))
                .andExpect(header().string("Retry-After", "3600"))
                .andExpect(jsonPath("$.retryAfterSeconds").value(3600));
    }

    @Test
    void hides_unexpected_errors_behind_internal_error() throws Exception {
        mvc.perform(get("/probe/crash"))
                .andExpect(problem(500, "INTERNAL_ERROR"))
                .andExpect(jsonPath("$", not(hasKey("detail"))))
                .andExpect(content().string(not(org.hamcrest.Matchers.containsString(SECRET))));
    }

    @Test
    void logs_unexpected_errors_without_their_message(CapturedOutput output) throws Exception {
        mvc.perform(get("/probe/crash")).andExpect(problem(500, "INTERNAL_ERROR"));

        assertThat(output.getAll())
                .contains("java.lang.IllegalStateException")
                .contains("ProbeController.crash")
                .doesNotContain(SECRET);
    }

    @Test
    void answers_not_found_to_an_unknown_route_and_to_a_wrong_method() throws Exception {
        mvc.perform(get("/v1/nothing-here")).andExpect(problem(404, "NOT_FOUND"));
        mvc.perform(post("/probe/refusal")).andExpect(problem(404, "NOT_FOUND"));
    }

    @Test
    void reuses_the_trace_id_of_a_valid_traceparent() throws Exception {
        mvc.perform(get("/probe/refusal")
                        .header("traceparent", "00-4bf92f3577b34da6a3ce929d0e0e4736-00f067aa0ba902b7-01"))
                .andExpect(jsonPath("$.traceId").value("4bf92f3577b34da6a3ce929d0e0e4736"));
    }

    private ResultActions send(String json) throws Exception {
        return mvc.perform(post("/probe/turns").contentType(MediaType.APPLICATION_JSON).content(json));
    }

    private static org.springframework.test.web.servlet.ResultMatcher problem(int status, String code) {
        return result -> {
            status().is(status).match(result);
            content().contentType(MediaType.APPLICATION_PROBLEM_JSON).match(result);
            jsonPath("$.status").value(status).match(result);
            jsonPath("$.code").value(code).match(result);
            jsonPath("$.title").isNotEmpty().match(result);
            jsonPath("$.type").value("https://api.bughunt.app/problems/" + code.toLowerCase().replace('_', '-'))
                    .match(result);
            jsonPath("$.traceId", matchesPattern("^[0-9a-f]{32}$")).match(result);
        };
    }

    record ProbeTurn(@NotNull @Min(1) Long huntVersion, @NotNull @Size(min = 1, max = 20) String message) {
    }

    @RestController
    static class ProbeController {

        @PostMapping("/probe/turns")
        void turn(@Valid @RequestBody ProbeTurn turn) {
        }

        @GetMapping("/probe/refusal")
        void refusal() {
            throw ApiException.of(ErrorCode.HUNT_VERSION_MISMATCH);
        }

        @GetMapping("/probe/quota")
        void quota() {
            throw ApiException.withRetryAfter(ErrorCode.DAILY_TURN_QUOTA_REACHED, 3600);
        }

        @GetMapping("/probe/crash")
        void crash() {
            throw new IllegalStateException(SECRET);
        }
    }
}
