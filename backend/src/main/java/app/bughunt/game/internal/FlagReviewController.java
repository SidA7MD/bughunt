package app.bughunt.game.internal;

import app.bughunt.catalog.Misconceptions;
import app.bughunt.identity.Access;
import app.bughunt.identity.Audience;
import app.bughunt.platform.ApiException;
import app.bughunt.platform.Cursors;
import app.bughunt.platform.ErrorCode;
import app.bughunt.platform.FieldErrorCode;
import app.bughunt.platform.FieldViolation;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * listTurnFlags (docs/modules/admin.md section 1): reported replies with their turn and the hunt's misconception, for
 * prompt review. An administrator sees a conversation only through a flagged turn, never by browsing hunts: this
 * shows the flagged turn alone. Reading is not audited.
 */
@RestController
class FlagReviewController {

    private static final String CURSOR_CONTEXT = "turn-flags";
    private static final int DEFAULT_LIMIT = 20;
    private static final int MAX_LIMIT = 50;

    private final JdbcClient jdbc;
    private final Misconceptions misconceptions;
    private final Cursors cursors;

    FlagReviewController(JdbcClient jdbc, Misconceptions misconceptions, Cursors cursors) {
        this.jdbc = jdbc;
        this.misconceptions = misconceptions;
        this.cursors = cursors;
    }

    @GetMapping("/v1/admin/turn-flags")
    @Access(Audience.ADMIN)
    ResponseEntity<Page> listTurnFlags(@RequestParam(required = false) Integer limit,
            @RequestParam(required = false) String cursor) {
        int size = limit(limit);
        Position after = cursor == null ? null : position(cursors.decode(CURSOR_CONTEXT, cursor));
        List<Row> rows = jdbc.sql("""
                        SELECT f.id, f.turn_id, f.reason, f.comment, f.created_at, t.hunt_id, t.number,
                               t.learner_message, t.reply_text, h.misconception_id
                        FROM game.turn_flags f
                        JOIN game.turns t ON t.id = f.turn_id
                        JOIN game.hunts h ON h.id = t.hunt_id
                        WHERE :afterId::uuid IS NULL OR (f.created_at, f.id) < (:afterTime::timestamptz, :afterId::uuid)
                        ORDER BY f.created_at DESC, f.id DESC
                        LIMIT :limit
                        """)
                .param("afterTime", after == null ? null : Timestamp.from(after.createdAt()))
                .param("afterId", after == null ? null : after.id())
                .param("limit", size + 1)
                .query((rs, row) -> new Row(rs.getObject("id", UUID.class), rs.getObject("turn_id", UUID.class),
                        rs.getString("reason"), rs.getString("comment"), rs.getTimestamp("created_at").toInstant(),
                        rs.getObject("hunt_id", UUID.class), rs.getInt("number"), rs.getString("learner_message"),
                        rs.getString("reply_text"), rs.getObject("misconception_id", UUID.class)))
                .list();
        String next = null;
        if (rows.size() > size) {
            rows = rows.subList(0, size);
            Row last = rows.getLast();
            next = cursors.encode(CURSOR_CONTEXT,
                    ChronoUnit.MICROS.between(Instant.EPOCH, last.createdAt()) + "|" + last.id());
        }
        Map<UUID, Misconceptions.Summary> summaries =
                misconceptions.summaries(rows.stream().map(Row::misconceptionId).distinct().toList());
        List<Review> items = rows.stream()
                .map(r -> new Review(new Views.TurnFlag(r.id(), r.turnId(), r.reason(), Views.time(r.createdAt())),
                        r.huntId(), r.number(), r.learnerMessage(), r.reply(), r.misconceptionId(),
                        summaries.get(r.misconceptionId()).title(), r.comment()))
                .toList();
        return ResponseEntity.ok().header(HttpHeaders.CACHE_CONTROL, "no-store").body(new Page(items, next));
    }

    private static Position position(String text) {
        int separator = text.indexOf('|');
        try {
            return new Position(Instant.EPOCH.plus(Long.parseLong(text.substring(0, separator)), ChronoUnit.MICROS),
                    UUID.fromString(text.substring(separator + 1)));
        } catch (RuntimeException e) {
            throw invalid("cursor", FieldErrorCode.INVALID_FORMAT);
        }
    }

    private static int limit(Integer limit) {
        if (limit == null) {
            return DEFAULT_LIMIT;
        }
        if (limit < 1 || limit > MAX_LIMIT) {
            throw invalid("limit", FieldErrorCode.OUT_OF_RANGE);
        }
        return limit;
    }

    private static ApiException invalid(String field, FieldErrorCode code) {
        return ApiException.withErrors(ErrorCode.VALIDATION_FAILED, List.of(new FieldViolation(field, code)));
    }

    private record Position(Instant createdAt, UUID id) {
    }

    private record Row(UUID id, UUID turnId, String reason, String comment, Instant createdAt, UUID huntId, int number,
            String learnerMessage, String reply, UUID misconceptionId) {
    }

    /** {@code TurnFlagReview}. */
    record Review(Views.TurnFlag flag, UUID huntId, int turnNumber, String learnerMessage, String studentReply,
            UUID misconceptionId, String misconceptionTitle, String comment) {
    }

    /** {@code TurnFlagReviewPage}. */
    record Page(List<Review> items, String nextCursor) {
    }
}
