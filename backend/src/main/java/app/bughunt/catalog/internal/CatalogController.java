package app.bughunt.catalog.internal;

import app.bughunt.identity.Access;
import app.bughunt.identity.Audience;
import app.bughunt.platform.ApiException;
import app.bughunt.platform.ErrorCode;
import app.bughunt.platform.PublicCache;
import jakarta.servlet.http.HttpServletRequest;
import java.util.List;
import java.util.UUID;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;

/** {@code listSubjects} and {@code listTopics}: public catalogue, cached with {@code ETag}. */
@RestController
class CatalogController {

    private final CatalogQueries queries;
    private final PublicCache cache;

    CatalogController(CatalogQueries queries, PublicCache cache) {
        this.queries = queries;
        this.cache = cache;
    }

    @GetMapping("/v1/subjects")
    @Access(Audience.PUBLIC)
    ResponseEntity<byte[]> listSubjects(HttpServletRequest request) {
        return cache.respond(request, new Items<>(queries.activeSubjects()));
    }

    /** An unknown or inactive subject answers 404, the same as any missing resource. */
    @GetMapping("/v1/subjects/{subjectId}/topics")
    @Access(Audience.PUBLIC)
    ResponseEntity<byte[]> listTopics(@PathVariable UUID subjectId, HttpServletRequest request) {
        if (!queries.isActiveSubject(subjectId)) {
            throw ApiException.of(ErrorCode.NOT_FOUND);
        }
        return cache.respond(request, new Items<>(queries.activeTopics(subjectId)));
    }

    /** {@code SubjectList} and {@code TopicList} of the contract. */
    record Items<T>(List<T> items) {
    }
}
