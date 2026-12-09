package app.bughunt.platform;

import java.util.Objects;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;

/**
 * The response of an idempotent action, stored with its effects and replayed unchanged for the same key.
 *
 * @param status   HTTP status of the success (200, 201, 202 or 204)
 * @param location {@code Location} header, or null when the operation has none
 * @param body     JSON body, or null for 204
 * @param replayed true when this is the stored response of an earlier request
 */
public record StoredResponse(int status, String location, String body, boolean replayed) {

    public StoredResponse {
        if (status < 200 || status > 299) {
            throw new IllegalArgumentException("Only a success is stored as a response; refusals are ApiException");
        }
    }

    public static StoredResponse of(int status, String location, String body) {
        return new StoredResponse(status, location, body, false);
    }

    StoredResponse asReplay() {
        return new StoredResponse(status, location, body, true);
    }

    /** The HTTP response, with {@code Idempotent-Replayed} and {@code Cache-Control: no-store}. */
    public ResponseEntity<String> toResponseEntity() {
        var response = ResponseEntity.status(status)
                .header("Idempotent-Replayed", Boolean.toString(replayed))
                .header(HttpHeaders.CACHE_CONTROL, "no-store");
        if (location != null) {
            response.header(HttpHeaders.LOCATION, location);
        }
        if (body == null) {
            return response.build();
        }
        return response.contentType(MediaType.APPLICATION_JSON).body(Objects.requireNonNull(body));
    }
}
