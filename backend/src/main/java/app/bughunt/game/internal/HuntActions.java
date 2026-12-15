package app.bughunt.game.internal;

import app.bughunt.admin.GameSettings;
import app.bughunt.admin.Settings;
import app.bughunt.catalog.Misconceptions;
import app.bughunt.classes.ClassMemberships;
import app.bughunt.engine.Engine;
import app.bughunt.identity.Administrators;
import app.bughunt.platform.ApiException;
import app.bughunt.platform.ErrorCode;
import app.bughunt.platform.FieldErrorCode;
import app.bughunt.platform.FieldViolation;
import app.bughunt.platform.Ids;
import app.bughunt.platform.Outbox;
import app.bughunt.realtime.EventType;
import app.bughunt.realtime.Feed;
import app.bughunt.realtime.ResourceType;
import java.security.SecureRandom;
import java.sql.Date;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/**
 * The hunt actions, each the body of one idempotent transaction (docs/04-idempotency-and-concurrency.md section 1.3).
 * No AI call here: a turn or diagnosis is recorded PENDING with its outbox job and answered 202 (ADR 0003).
 *
 * <p>Checks run in the order of docs/modules/hunts.md section 3, so a request breaking several rules always gets the
 * same code.
 */
@Service
class HuntActions {

    static final String GENERATE_REPLY = "GENERATE_REPLY";
    static final String JUDGE_DIAGNOSIS = "JUDGE_DIAGNOSIS";

    private final Hunts hunts;
    private final Turns turns;
    private final Diagnoses diagnoses;
    private final Hints hints;
    private final Flags flags;
    private final Resolution resolution;
    private final Misconceptions misconceptions;
    private final Settings settings;
    private final Engine engine;
    private final Outbox outbox;
    private final Personas personas;
    private final ClassMemberships classes;
    private final Administrators administrators;
    private final Feed feed;
    private final Ids ids;
    private final JdbcClient jdbc;
    private final Clock clock;
    private final SecureRandom random = new SecureRandom();

    HuntActions(Hunts hunts, Turns turns, Diagnoses diagnoses, Hints hints, Flags flags, Resolution resolution,
            Misconceptions misconceptions, Settings settings, Engine engine, Outbox outbox, Personas personas,
            ClassMemberships classes, Administrators administrators, Feed feed, Ids ids, JdbcClient jdbc,
            Clock clock) {
        this.hunts = hunts;
        this.turns = turns;
        this.diagnoses = diagnoses;
        this.hints = hints;
        this.flags = flags;
        this.resolution = resolution;
        this.misconceptions = misconceptions;
        this.settings = settings;
        this.engine = engine;
        this.outbox = outbox;
        this.personas = personas;
        this.classes = classes;
        this.administrators = administrators;
        this.feed = feed;
        this.ids = ids;
        this.jdbc = jdbc;
        this.clock = clock;
    }

    /**
     * createHunt. The learner's quota row is locked first: two hunts started at once by the same learner are checked
     * one after the other against S-09 and S-05. With a class id the hunt is a CLASS hunt and counts for that class;
     * a class the learner is not a member of does not exist for them.
     */
    Hunts.Hunt createHunt(UUID learnerId, UUID topicId, String language, boolean codeSwitching,
            String difficulty, UUID classId) {
        inTransaction();
        if (classId != null && !classes.isMember(classId, learnerId)) {
            throw ApiException.of(ErrorCode.NOT_FOUND);
        }
        Instant now = clock.instant();
        GameSettings limits = checkStartLimits(learnerId, now);
        List<UUID> candidates = misconceptions.drawable(topicId, language, difficulty);
        if (candidates.isEmpty()) {
            throw ApiException.of(ErrorCode.TOPIC_NOT_AVAILABLE);
        }
        return start(learnerId, draw(learnerId, candidates), topicId, language, codeSwitching, difficulty,
                classId == null ? "PRACTICE" : "CLASS", classId, limits, now);
    }

    /**
     * createTrialHunt: the author plays their own misconception, whatever its status, under the same rules and
     * limits, never counted (BR-13). Its topic and difficulty must be the misconception's; it has no class. The
     * misconception must be complete as for a submission, so that the hunt can be judged and revealed.
     */
    Hunts.Hunt createTrialHunt(UUID authorId, UUID misconceptionId, UUID topicId, String language,
            boolean codeSwitching, String difficulty, UUID classId) {
        inTransaction();
        Misconceptions.Misconception m = misconceptions.find(misconceptionId)
                .filter(found -> authorId.equals(found.authorId()))
                .orElseThrow(() -> ApiException.of(ErrorCode.NOT_FOUND));
        List<FieldViolation> errors = new ArrayList<>();
        if (!m.topicId().equals(topicId)) {
            errors.add(new FieldViolation("topicId", FieldErrorCode.NOT_ALLOWED));
        }
        if (!m.difficulty().equals(difficulty)) {
            errors.add(new FieldViolation("difficulty", FieldErrorCode.NOT_ALLOWED));
        }
        if (classId != null) {
            errors.add(new FieldViolation("classId", FieldErrorCode.NOT_ALLOWED));
        }
        if (!errors.isEmpty()) {
            throw ApiException.withErrors(ErrorCode.VALIDATION_FAILED, errors);
        }
        List<FieldViolation> missing = new ArrayList<>();
        if (m.correctConception() == null) {
            missing.add(new FieldViolation("correctConception", FieldErrorCode.REQUIRED));
        }
        if (m.whyTempting() == null) {
            missing.add(new FieldViolation("whyTempting", FieldErrorCode.REQUIRED));
        }
        if (m.symptoms().isEmpty()) {
            missing.add(new FieldViolation("symptoms", FieldErrorCode.REQUIRED));
        }
        if (m.hints().isEmpty()) {
            missing.add(new FieldViolation("hints", FieldErrorCode.REQUIRED));
        }
        if (!missing.isEmpty()) {
            throw ApiException.withErrors(ErrorCode.MISCONCEPTION_INCOMPLETE, missing);
        }
        Instant now = clock.instant();
        GameSettings limits = checkStartLimits(authorId, now);
        return start(authorId, m.id(), topicId, language, codeSwitching, difficulty, "TRIAL", null, limits, now);
    }

    /** Unresolved hunts (S-09), then hunts started today (S-05), with the learner's quota row locked. */
    private GameSettings checkStartLimits(UUID learnerId, Instant now) {
        GameSettings limits = settings.current();
        int huntsStarted = lockQuota(learnerId, now).huntsStarted();
        if (hunts.countUnresolved(learnerId) >= limits.maxActiveHunts()) {
            throw ApiException.of(ErrorCode.ACTIVE_HUNT_LIMIT_REACHED);
        }
        if (huntsStarted >= limits.dailyHuntQuota()) {
            throw ApiException.withRetryAfter(ErrorCode.DAILY_HUNT_QUOTA_REACHED, secondsToMidnight(now));
        }
        return limits;
    }

    /** A new hunt with the limits of now, fixed for its whole life, and one more hunt counted today. */
    private Hunts.Hunt start(UUID learnerId, UUID misconceptionId, UUID topicId, String language,
            boolean codeSwitching, String difficulty, String mode, UUID classId, GameSettings limits, Instant now) {
        Personas.Persona persona = personas.next(language);
        Hunts.Hunt hunt = new Hunts.Hunt(ids.next(), learnerId, misconceptionId, topicId, language, codeSwitching,
                difficulty, mode, classId, "ACTIVE", null, persona.displayName(), persona.avatarKey(), 0,
                limits.turnLimit(), 0, limits.diagnosisAttemptLimit(), limits.hintLimit(), limits.hintPenaltyPoints(),
                limits.inactivityExpiryMinutes(), null, null, null, List.of(), null, now, now, now,
                now.plus(Duration.ofMinutes(limits.inactivityExpiryMinutes())), null, 1);
        hunts.insert(hunt);
        jdbc.sql("UPDATE game.daily_quotas SET hunts_started = hunts_started + 1 WHERE learner_id = :learner AND day = :day")
                .param("learner", learnerId)
                .param("day", Date.valueOf(day(now)))
                .update();
        return hunts.find(hunt.id()).orElseThrow();
    }

    /** createTurn: ownership, status, version, pending job, daily quota, content screening. */
    Turns.Turn createTurn(UUID learnerId, UUID huntId, long huntVersion, String message) {
        inTransaction();
        Hunts.Hunt hunt = hunts.lock(huntId, learnerId).orElseThrow(() -> ApiException.of(ErrorCode.NOT_FOUND));
        if (hunt.resolved()) {
            throw ApiException.of(ErrorCode.HUNT_NOT_ACTIVE);
        }
        checkVersionAndIdle(hunt, huntVersion);
        Instant now = clock.instant();
        GameSettings limits = settings.current();
        Quota quota = lockQuota(learnerId, now);
        if (quota.turnsSent() >= limits.dailyTurnQuota()) {
            throw ApiException.withRetryAfter(ErrorCode.DAILY_TURN_QUOTA_REACHED, secondsToMidnight(now));
        }
        if (!engine.accepts(message)) {
            throw ApiException.of(ErrorCode.MESSAGE_REJECTED);
        }
        Turns.Turn turn = turns.insertPending(ids.next(), hunt.id(), message, now);
        hunts.markPending(hunt.id(), "TURN", turn.id(), now, expiry(now, hunt));
        jdbc.sql("UPDATE game.daily_quotas SET turns_sent = turns_sent + 1 WHERE learner_id = :learner AND day = :day")
                .param("learner", learnerId)
                .param("day", Date.valueOf(day(now)))
                .update();
        outbox.enqueue(GENERATE_REPLY, "turn:" + turn.id(), Jobs.payload(hunt.id(), turn.id()));
        return turn;
    }

    /** createDiagnosis: ownership, status, already matched, version, pending job, content screening. */
    Diagnoses.Diagnosis createDiagnosis(UUID learnerId, UUID huntId, long huntVersion, String statement) {
        inTransaction();
        Hunts.Hunt hunt = hunts.lock(huntId, learnerId).orElseThrow(() -> ApiException.of(ErrorCode.NOT_FOUND));
        if (hunt.resolved()) {
            throw ApiException.of(ErrorCode.HUNT_NOT_ACTIVE);
        }
        if ("CORRECTING".equals(hunt.status())) {
            throw ApiException.of(ErrorCode.DIAGNOSIS_ALREADY_MATCHED);
        }
        checkVersionAndIdle(hunt, huntVersion);
        if (!engine.accepts(statement)) {
            throw ApiException.of(ErrorCode.MESSAGE_REJECTED);
        }
        Instant now = clock.instant();
        Diagnoses.Diagnosis diagnosis = diagnoses.insertPending(ids.next(), hunt.id(),
                hunt.diagnosisAttemptsUsed() + 1, statement, now);
        hunts.markPending(hunt.id(), "DIAGNOSIS", diagnosis.id(), now, expiry(now, hunt));
        outbox.enqueue(JUDGE_DIAGNOSIS, "diagnosis:" + diagnosis.id(), Jobs.payload(hunt.id(), diagnosis.id()));
        return diagnosis;
    }

    /**
     * abandonHunt: REVEALED, with outcome ABANDONED from ACTIVE and SPOTTED_NOT_FIXED from CORRECTING, where the learner
     * already named the belief and keeps that credit. A pending turn or diagnosis is failed and its late result
     * discarded.
     */
    Hunts.Hunt abandon(UUID learnerId, UUID huntId, long huntVersion) {
        inTransaction();
        Hunts.Hunt hunt = hunts.lock(huntId, learnerId).orElseThrow(() -> ApiException.of(ErrorCode.NOT_FOUND));
        if (hunt.resolved()) {
            throw ApiException.of(ErrorCode.HUNT_NOT_ACTIVE);
        }
        if (hunt.version() != huntVersion) {
            throw ApiException.of(ErrorCode.HUNT_VERSION_MISMATCH);
        }
        String outcome = "CORRECTING".equals(hunt.status()) ? "SPOTTED_NOT_FIXED" : "ABANDONED";
        resolution.resolve(hunt, "REVEALED", outcome, hunt.turnCount(), clock.instant());
        return hunts.find(hunt.id()).orElseThrow();
    }

    /**
     * createHint: ownership, status, version, hints left. Allowed while a turn or diagnosis is pending and in
     * CORRECTING (docs/modules/hunts.md section 3). The next authored hint is revealed at the hunt's penalty (S-06
     * fixed at creation); a hunt offers at most its hint limit (S-03) and never more hints than were authored.
     */
    RevealedHint createHint(UUID learnerId, UUID huntId, long huntVersion) {
        inTransaction();
        Hunts.Hunt hunt = hunts.lock(huntId, learnerId).orElseThrow(() -> ApiException.of(ErrorCode.NOT_FOUND));
        if (hunt.resolved()) {
            throw ApiException.of(ErrorCode.HUNT_NOT_ACTIVE);
        }
        if (hunt.version() != huntVersion) {
            throw ApiException.of(ErrorCode.HUNT_VERSION_MISMATCH);
        }
        Misconceptions.Misconception misconception = misconceptions.find(hunt.misconceptionId()).orElseThrow();
        int revealed = hints.count(hunt.id());
        if (revealed >= hintsOffered(hunt, misconception)) {
            throw ApiException.of(ErrorCode.HINT_LIMIT_REACHED);
        }
        Misconceptions.Hint authored = misconception.hints().get(revealed);
        Instant now = clock.instant();
        Hints.Revealed hint = new Hints.Revealed(ids.next(), authored.level(), hunt.hintPenalty(), now);
        hints.insert(hunt.id(), hint);
        hunts.recordHint(hunt.id(), now, expiry(now, hunt));
        return new RevealedHint(hint, authored.text(), misconception.language());
    }

    /** Hints this hunt can reveal in all: its limit, fixed at creation, within the authored hints. */
    static int hintsOffered(Hunts.Hunt hunt, Misconceptions.Misconception misconception) {
        return Math.min(hunt.hintLimit(), misconception.hints().size());
    }

    /**
     * flagTurn: ownership of the hunt and the turn, a completed reply, one report per learner and turn. Any hunt state:
     * a bad reply can be reported after resolution too. Administrators get {@code admin.turn_flagged}.
     */
    Flags.Flag flagTurn(UUID learnerId, UUID huntId, UUID turnId, String reason, String comment) {
        inTransaction();
        hunts.find(huntId, learnerId).orElseThrow(() -> ApiException.of(ErrorCode.NOT_FOUND));
        Turns.Turn turn = turns.find(huntId, turnId).orElseThrow(() -> ApiException.of(ErrorCode.NOT_FOUND));
        if (!"COMPLETED".equals(turn.status())) {
            throw ApiException.of(ErrorCode.TURN_NOT_COMPLETED);
        }
        Flags.Flag flag = new Flags.Flag(ids.next(), turn.id(), learnerId, reason, comment, clock.instant());
        if (!flags.insert(flag)) {
            throw ApiException.of(ErrorCode.TURN_ALREADY_FLAGGED);
        }
        for (UUID administrator : administrators.active()) {
            feed.publish(administrator, EventType.ADMIN_TURN_FLAGGED, ResourceType.TURN_FLAG, flag.id(), null, null);
        }
        return flag;
    }

    private static void checkVersionAndIdle(Hunts.Hunt hunt, long huntVersion) {
        if (hunt.version() != huntVersion) {
            throw ApiException.of(ErrorCode.HUNT_VERSION_MISMATCH);
        }
        if (hunt.busy()) {
            throw ApiException.of(ErrorCode.HUNT_BUSY);
        }
    }

    /**
     * Prefers misconceptions the learner has never met, then the one met longest ago (docs/05 section 9). Ties are
     * broken at random so two learners do not always get the same one.
     */
    private UUID draw(UUID learnerId, List<UUID> candidates) {
        Map<UUID, Instant> last = hunts.lastPlayed(learnerId, candidates).stream()
                .collect(Collectors.toMap(Hunts.LastPlayed::misconceptionId, Hunts.LastPlayed::at));
        List<UUID> unseen = candidates.stream().filter(id -> !last.containsKey(id)).toList();
        if (!unseen.isEmpty()) {
            return unseen.get(random.nextInt(unseen.size()));
        }
        return candidates.stream().min(Comparator.comparing(last::get)).orElseThrow();
    }

    /** Takes the learner's row for today, created if absent, and keeps it locked until the transaction ends. */
    private Quota lockQuota(UUID learnerId, Instant now) {
        return jdbc.sql("""
                        INSERT INTO game.daily_quotas (learner_id, day) VALUES (:learner, :day)
                        ON CONFLICT (learner_id, day) DO UPDATE SET hunts_started = daily_quotas.hunts_started
                        RETURNING hunts_started, turns_sent
                        """)
                .param("learner", learnerId)
                .param("day", Date.valueOf(day(now)))
                .query((rs, row) -> new Quota(rs.getInt("hunts_started"), rs.getInt("turns_sent")))
                .single();
    }

    /** S-04 as fixed when the hunt was created: a later settings change never moves a running hunt's deadline. */
    private static Instant expiry(Instant now, Hunts.Hunt hunt) {
        return now.plus(Duration.ofMinutes(hunt.inactivityMinutes()));
    }

    private static LocalDate day(Instant now) {
        return LocalDate.ofInstant(now, ZoneOffset.UTC);
    }

    /** Quotas reset at midnight UTC (S-05, S-07). */
    private static int secondsToMidnight(Instant now) {
        Instant midnight = day(now).plusDays(1).atStartOfDay(ZoneOffset.UTC).toInstant();
        return (int) Math.max(1, Duration.between(now, midnight).toSeconds());
    }

    private static void inTransaction() {
        if (!TransactionSynchronizationManager.isActualTransactionActive()) {
            throw new IllegalStateException("A hunt action runs inside its idempotent transaction");
        }
    }

    private record Quota(int huntsStarted, int turnsSent) {
    }

    /** A hint just revealed, with its authored text in the misconception's language. */
    record RevealedHint(Hints.Revealed hint, String text, String language) {
    }
}
