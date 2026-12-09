package app.bughunt.realtime.internal;

import app.bughunt.identity.Caller;
import app.bughunt.identity.SessionsRevoked;
import java.io.IOException;
import java.time.Clock;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicLong;
import org.springframework.http.MediaType;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

/**
 * Open event streams of this instance (docs/06-realtime.md section 4).
 *
 * <p>Every delivery goes through {@link #drain}: send the rows after the last sequence this stream sent, in order. A
 * stream opened with {@code Last-Event-ID}, a notification, a reconnection of the listener: all end in a drain, so a
 * stream never skips nor repeats a sequence.
 */
@Component
class StreamHub {

    static final int MAX_STREAMS_PER_ACCOUNT = 3;
    private static final int BATCH = 200;

    private final FeedStore feed;
    private final Clock clock;
    private final Map<UUID, List<Stream>> byAccount = new ConcurrentHashMap<>();
    private final AtomicLong opened = new AtomicLong();

    StreamHub(FeedStore feed, Clock clock) {
        this.feed = feed;
        this.clock = clock;
    }

    /**
     * Opens a stream that ends when the access token expires. With {@code lastEventId}, missed events come first;
     * without, only events after now. A fourth stream of the account closes the oldest.
     */
    SseEmitter open(Caller caller, Long lastEventId) {
        Duration life = Duration.between(clock.instant(), caller.tokenExpiresAt());
        SseEmitter emitter = new SseEmitter(Math.max(1L, life.toMillis()));
        long start = lastEventId != null ? lastEventId : feed.lastSequence(caller.accountId());
        Stream stream = new Stream(caller.accountId(), caller.sessionId(), emitter, opened.incrementAndGet(), start);
        emitter.onCompletion(() -> remove(stream));
        emitter.onTimeout(() -> close(stream));
        emitter.onError(error -> remove(stream));
        List<Stream> streams = byAccount.computeIfAbsent(caller.accountId(), id -> new CopyOnWriteArrayList<>());
        streams.add(stream);
        while (streams.size() > MAX_STREAMS_PER_ACCOUNT) {
            streams.stream().min(Comparator.comparingLong(Stream::order)).ifPresent(this::close);
        }
        comment(stream, "open");
        drain(stream);
        return emitter;
    }

    void drainAccount(UUID accountId) {
        byAccount.getOrDefault(accountId, List.of()).forEach(this::drain);
    }

    void drainAll() {
        byAccount.values().forEach(streams -> streams.forEach(this::drain));
    }

    int openStreams(UUID accountId) {
        return byAccount.getOrDefault(accountId, List.of()).size();
    }

    /** Logout, sessions beyond the limit, refresh reuse, deletion: their streams close once the change commits. */
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT, fallbackExecution = true)
    void on(SessionsRevoked revoked) {
        for (Stream stream : new ArrayList<>(byAccount.getOrDefault(revoked.accountId(), List.of()))) {
            if (revoked.sessionIds().contains(stream.sessionId())) {
                close(stream);
            }
        }
    }

    /** Cloudflare closes idle connections after 100 seconds. */
    @Scheduled(fixedDelayString = "${bughunt.realtime.keepalive:PT20S}")
    void keepAlive() {
        byAccount.values().forEach(streams -> streams.forEach(stream -> comment(stream, "keepalive")));
    }

    /** A comment line: sends the response headers at once on open, and keeps idle connections alive. */
    private void comment(Stream stream, String text) {
        synchronized (stream) {
            try {
                stream.emitter().send(SseEmitter.event().comment(text));
            } catch (IOException | IllegalStateException e) {
                close(stream);
            }
        }
    }

    private void drain(Stream stream) {
        synchronized (stream) {
            if (stream.closed) {
                return;
            }
            try {
                List<FeedStore.Signal> batch;
                do {
                    batch = feed.after(stream.accountId(), stream.lastSent, BATCH);
                    for (FeedStore.Signal signal : batch) {
                        stream.emitter().send(SseEmitter.event()
                                .id(Long.toString(signal.sequence()))
                                .name(signal.type())
                                .data(signal, MediaType.APPLICATION_JSON));
                        stream.lastSent = signal.sequence();
                    }
                } while (batch.size() == BATCH);
            } catch (IOException | IllegalStateException e) {
                close(stream);
            }
        }
    }

    private void close(Stream stream) {
        stream.closed = true;
        remove(stream);
        try {
            stream.emitter().complete();
        } catch (IllegalStateException alreadyDone) {
            // Completed by the client or the container meanwhile.
        }
    }

    private void remove(Stream stream) {
        List<Stream> streams = byAccount.get(stream.accountId());
        if (streams != null) {
            streams.remove(stream);
            byAccount.computeIfPresent(stream.accountId(), (id, list) -> list.isEmpty() ? null : list);
        }
    }

    private static final class Stream {

        private final UUID accountId;
        private final UUID sessionId;
        private final SseEmitter emitter;
        private final long order;
        private long lastSent;
        private volatile boolean closed;

        Stream(UUID accountId, UUID sessionId, SseEmitter emitter, long order, long lastSent) {
            this.accountId = accountId;
            this.sessionId = sessionId;
            this.emitter = emitter;
            this.order = order;
            this.lastSent = lastSent;
        }

        UUID accountId() {
            return accountId;
        }

        UUID sessionId() {
            return sessionId;
        }

        SseEmitter emitter() {
            return emitter;
        }

        long order() {
            return order;
        }
    }
}
