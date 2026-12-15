package app.bughunt.platform;

import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

/**
 * Public data cached by clients and shared caches: {@code getAppConfig}, {@code listSubjects}, {@code listTopics}
 * (docs/01-conventions.md section 9).
 *
 * <p>The {@code ETag} is a strong validator derived from the exact response bytes, written as the contract's
 * {@code "<digits>"} form, so any change of content changes it. A matching {@code If-None-Match} answers 304.
 */
@Component
public class PublicCache {

    /** Written as the contract's pattern requires ({@code ^public, max-age=[0-9]{1,6}$}): directive order matters. */
    private static final String PUBLIC = "public, max-age=300";

    private final JsonMapper json;

    PublicCache(JsonMapper json) {
        this.json = json;
    }

    public ResponseEntity<byte[]> respond(HttpServletRequest request, Object body) {
        byte[] bytes = json.writeValueAsBytes(body);
        String etag = ETags.of(bytes);
        if (ETags.matches(request.getHeader(HttpHeaders.IF_NONE_MATCH), etag)) {
            return ResponseEntity.status(HttpStatus.NOT_MODIFIED).eTag(etag).header(HttpHeaders.CACHE_CONTROL, PUBLIC)
                    .build();
        }
        return ResponseEntity.ok()
                .eTag(etag)
                .header(HttpHeaders.CACHE_CONTROL, PUBLIC)
                .contentType(MediaType.APPLICATION_JSON)
                .body(bytes);
    }
}
