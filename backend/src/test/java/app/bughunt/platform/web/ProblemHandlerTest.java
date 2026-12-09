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
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.CannotGetJdbcConnectionException;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.context.request.async.AsyncRequestNotUsableException;

/**
 * Every error is an RFC 9457 problem with a catalogue code and a trace id (docs/03-errors.md). The probe
 * controller exists only in tests: phase 1 has no operation with a request body yet.
 */
@WebMvcTest(controllers = ProblemHandlerTest.ProbeController.class)
@Import(ProblemHandlerTest.ProbeController.class)
@ExtendWith(OutputCaptureExtension.class)
class ProblemHandlerTest {

    private static final String SECRET = "Writing b = a creates an independent copy";
    private static final String KEY = UUID.randomUUID().toString();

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
    void maps_constraint_violations_to_field_codes() throws Exception {
        send("{\"huntVersion\": 0, \"message\": \"" + "x".repeat(21) + "\"}")
                .andExpect(problem(400, "VALIDATION_FAILED"))
                .andExpect(jsonPath("$.errors[?(@.field == 'huntVersion')].code").value("OUT_OF_RANGE"))
                .andExpect(jsonPath("$.errors[?(@.field == 'message')].code").value("TOO_LONG"));
        send("{\"huntVersion\": 9, \"message\": \"\"}")
                .andExpect(jsonPath("$.errors[0].code").value("TOO_SHORT"));
        send("{\"huntVersion\": 9}")
                .andExpect(jsonPath("$.errors[0].field").value("message"))
                .andExpect(jsonPath("$.errors[0].code").value("REQUIRED"));
    }

    @Test
    void reports_a_missing_parameter_as_required() throws Exception {
        mvc.perform(get("/probe/page").header("X-App-Platform", "WEB"))
                .andExpect(problem(400, "VALIDATION_FAILED"))
                .andExpect(jsonPath("$.errors[0].field").value("limit"))
                .andExpect(jsonPath("$.errors[0].code").value("REQUIRED"));
    }

    /** A header name such as X-App-Platform breaks the FieldError.field pattern: no field error for headers. */
    @Test
    void answers_malformed_request_to_a_missing_or_badly_typed_header() throws Exception {
        mvc.perform(get("/probe/page").param("limit", "20"))
                .andExpect(problem(400, "MALFORMED_REQUEST"))
                .andExpect(jsonPath("$", not(hasKey("errors"))));
        write(KEY, "\"3\"").andExpect(status().isNoContent());
        write("not-a-uuid", "\"3\"")
                .andExpect(problem(400, "MALFORMED_REQUEST"))
                .andExpect(jsonPath("$", not(hasKey("errors"))));
    }

    @Test
    void answers_idempotency_key_required_to_a_missing_idempotency_key() throws Exception {
        write(null, "\"3\"").andExpect(problem(400, "IDEMPOTENCY_KEY_REQUIRED"));
    }

    @Test
    void answers_precondition_required_to_a_missing_if_match() throws Exception {
        write(KEY, null).andExpect(problem(428, "PRECONDITION_REQUIRED"));
    }

    @Test
    void reports_a_badly_typed_parameter_as_invalid_format() throws Exception {
        mvc.perform(get("/probe/page").header("X-App-Platform", "WEB").param("limit", "twenty"))
                .andExpect(problem(400, "VALIDATION_FAILED"))
                .andExpect(jsonPath("$.errors[0].field").value("limit"))
                .andExpect(jsonPath("$.errors[0].code").value("INVALID_FORMAT"));
    }

    @Test
    void answers_malformed_request_to_a_wrong_content_type() throws Exception {
        mvc.perform(post("/probe/turns").contentType(MediaType.TEXT_PLAIN).content("hello"))
                .andExpect(problem(400, "MALFORMED_REQUEST"));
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
    void answers_service_unavailable_with_retry_after_when_the_database_is_down() throws Exception {
        mvc.perform(get("/probe/database-down"))
                .andExpect(problem(503, "SERVICE_UNAVAILABLE"))
                .andExpect(header().string("Retry-After", "30"))
                .andExpect(jsonPath("$.retryAfterSeconds").value(30))
                .andExpect(header().string("Cache-Control", "no-store"));
    }

    /** A client that hangs up (a closed event stream) is not an error: nothing to answer, nothing logged as one. */
    @Test
    void stays_quiet_when_the_client_is_gone(CapturedOutput output) throws Exception {
        mvc.perform(get("/probe/client-gone"));

        assertThat(output.getAll()).doesNotContain("Unexpected error").doesNotContain("Failure in @ExceptionHandler");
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

    private ResultActions write(String idempotencyKey, String ifMatch) throws Exception {
        var request = post("/probe/writes");
        if (idempotencyKey != null) {
            request.header("Idempotency-Key", idempotencyKey);
        }
        if (ifMatch != null) {
            request.header("If-Match", ifMatch);
        }
        return mvc.perform(request);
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

        @GetMapping("/probe/page")
        void page(@RequestHeader("X-App-Platform") String platform, @RequestParam int limit) {
        }

        @PostMapping("/probe/writes")
        @ResponseStatus(HttpStatus.NO_CONTENT)
        void write(@RequestHeader("Idempotency-Key") UUID key, @RequestHeader("If-Match") String ifMatch) {
        }

        @GetMapping("/probe/refusal")
        void refusal() {
            throw ApiException.of(ErrorCode.HUNT_VERSION_MISMATCH);
        }

        @GetMapping("/probe/quota")
        void quota() {
            throw ApiException.withRetryAfter(ErrorCode.DAILY_TURN_QUOTA_REACHED, 3600);
        }

        @GetMapping("/probe/database-down")
        void databaseDown() {
            throw new CannotGetJdbcConnectionException("Failed to obtain JDBC Connection");
        }

        @GetMapping("/probe/client-gone")
        void clientGone() throws AsyncRequestNotUsableException {
            throw new AsyncRequestNotUsableException("Response not usable after response errors.");
        }

        @GetMapping("/probe/crash")
        void crash() {
            throw new IllegalStateException(SECRET);
        }
    }
}
