package app.bughunt.classes.internal;

import app.bughunt.admin.Settings;
import app.bughunt.catalog.Misconceptions;
import app.bughunt.classes.ClassHunts;
import app.bughunt.classes.ClassMemberships;
import app.bughunt.identity.AccountDeleted;
import app.bughunt.identity.DisplayNames;
import app.bughunt.platform.ApiException;
import app.bughunt.platform.ErrorCode;
import app.bughunt.platform.Ids;
import app.bughunt.realtime.EventType;
import app.bughunt.realtime.Feed;
import app.bughunt.realtime.ResourceType;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Classes, memberships and the class report (docs/modules/reports-and-classes.md sections 3 and 4, ADR 0008).
 *
 * <p>Privacy lives here: a misconception with fewer than {@value #MIN_PLAYS} plays is not listed, so a single
 * learner's result cannot be inferred; individual totals only for members who consented; conversations and
 * diagnoses never. Only hunts started with the class id count.
 */
@Service
class ClassService implements ClassMemberships {

    /** ADR 0008: below this many plays a misconception is hidden from the class report. */
    static final int MIN_PLAYS = 5;
    /** No 0, O, 1 or I: the contract's {@code joinCode} pattern. */
    private static final String CODE_ALPHABET = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789";
    private static final int CODE_LENGTH = 6;
    private static final int CODE_ATTEMPTS = 10;

    private final ClassStore store;
    private final ClassHunts hunts;
    private final Misconceptions misconceptions;
    private final DisplayNames names;
    private final Settings settings;
    private final Feed feed;
    private final Ids ids;
    private final TransactionTemplate transactions;
    private final Clock clock;
    private final SecureRandom random = new SecureRandom();

    ClassService(ClassStore store, ClassHunts hunts, Misconceptions misconceptions, DisplayNames names,
            Settings settings, Feed feed, Ids ids, PlatformTransactionManager transactionManager, Clock clock) {
        this.store = store;
        this.hunts = hunts;
        this.misconceptions = misconceptions;
        this.names = names;
        this.settings = settings;
        this.feed = feed;
        this.ids = ids;
        this.transactions = new TransactionTemplate(transactionManager);
        this.clock = clock;
    }

    @Override
    public boolean isMember(UUID classId, UUID learnerId) {
        return store.isMember(classId, learnerId);
    }

    /** createClass: a fresh join code and the member limit S-08 of now. Runs in the idempotent transaction. */
    ClassStore.ClassRow create(UUID instructorId, String name) {
        Instant now = clock.instant();
        int limit = settings.current().classMemberLimit();
        for (int attempt = 0; attempt < CODE_ATTEMPTS; attempt++) {
            ClassStore.ClassRow row = new ClassStore.ClassRow(ids.next(), instructorId, name, joinCode(), 0, limit,
                    now);
            if (store.insert(row)) {
                return row;
            }
        }
        throw new IllegalStateException("No free join code after " + CODE_ATTEMPTS + " attempts");
    }

    /**
     * joinClass: the class row is locked, so concurrent joins are counted one after the other against its limit.
     * Order: code (CLASS_JOIN_CODE_INVALID), membership (ALREADY_CLASS_MEMBER), limit (CLASS_FULL).
     */
    ClassStore.MembershipRow join(UUID learnerId, String joinCode, boolean consent) {
        ClassStore.ClassRow row = store.lockByCode(joinCode)
                .orElseThrow(() -> ApiException.of(ErrorCode.CLASS_JOIN_CODE_INVALID));
        if (store.isMember(row.id(), learnerId)) {
            throw ApiException.of(ErrorCode.ALREADY_CLASS_MEMBER);
        }
        if (row.memberCount() >= row.memberLimit()) {
            throw ApiException.of(ErrorCode.CLASS_FULL);
        }
        ClassStore.MembershipRow membership = new ClassStore.MembershipRow(ids.next(), row.id(), learnerId, consent,
                clock.instant(), row.name(), row.instructorId());
        store.addMember(membership);
        feed.publish(row.instructorId(), EventType.CLASS_MEMBER_JOINED, ResourceType.CLASS, row.id(), null, null);
        return membership;
    }

    /** leaveClass: the learner and their consent leave at once; past CLASS hunts no longer count for the class. */
    void leave(UUID learnerId, UUID membershipId) {
        transactions.executeWithoutResult(status -> {
            ClassStore.MembershipRow membership = store.lockMembership(membershipId, learnerId)
                    .orElseThrow(() -> ApiException.of(ErrorCode.NOT_FOUND));
            store.removeMember(membership);
        });
    }

    /** getClassReport, computed on read so that a learner who leaves is gone from the next read. */
    Report report(ClassStore.ClassRow row) {
        List<ClassStore.MembershipRow> members = store.members(row.id());
        List<ClassHunts.Play> plays = hunts.resolved(row.id(),
                members.stream().map(ClassStore.MembershipRow::learnerId).toList());
        Map<UUID, Misconceptions.Summary> summaries =
                misconceptions.summaries(plays.stream().map(ClassHunts.Play::misconceptionId).distinct().toList());
        Map<UUID, Misconceptions.TopicSummary> topics =
                misconceptions.topics(summaries.values().stream().map(Misconceptions.Summary::topicId).toList());

        List<Stat> stats = new ArrayList<>();
        plays.stream().collect(Collectors.groupingBy(ClassHunts.Play::misconceptionId)).forEach((id, played) -> {
            Misconceptions.Summary summary = summaries.get(id);
            if (played.size() < MIN_PLAYS || summary == null) {
                return;
            }
            long spotted = played.stream().filter(p -> spotted(p.outcome())).count();
            long fixed = played.stream().filter(p -> "SPOTTED_AND_FIXED".equals(p.outcome())).count();
            stats.add(new Stat(id, summary.title(), topics.get(summary.topicId()), played.size(),
                    percent(spotted, played.size()), percent(fixed, played.size())));
        });
        // The biggest gaps first: least often spotted, then most played.
        stats.sort(Comparator.comparingInt(Stat::spottedPercent).thenComparing(Stat::plays, Comparator.reverseOrder())
                .thenComparing(Stat::title));

        List<ClassStore.MembershipRow> consenting = members.stream()
                .filter(ClassStore.MembershipRow::consentToShare).toList();
        Map<UUID, String> displayNames = names.of(consenting.stream().map(ClassStore.MembershipRow::learnerId).toList());
        Map<UUID, List<ClassHunts.Play>> byLearner =
                plays.stream().collect(Collectors.groupingBy(ClassHunts.Play::learnerId));
        List<LearnerTotals> learners = new ArrayList<>();
        for (ClassStore.MembershipRow member : consenting) {
            String name = displayNames.get(member.learnerId());
            if (name != null) {
                learners.add(totals(name, byLearner.getOrDefault(member.learnerId(), List.of())));
            }
        }
        learners.sort(Comparator.comparing(LearnerTotals::displayName));
        return new Report(row.id(), members.size(), consenting.size(), stats, learners);
    }

    /** BR-16: in the deletion transaction. */
    @EventListener
    void on(AccountDeleted deleted) {
        store.deleteAccount(deleted.accountId());
    }

    /** Best result per misconception the learner played in this class, as in the learner report. */
    private static LearnerTotals totals(String name, List<ClassHunts.Play> plays) {
        Map<UUID, Integer> best = new HashMap<>();
        for (ClassHunts.Play play : plays) {
            best.merge(play.misconceptionId(), rank(play.outcome()), Math::min);
        }
        int mastered = (int) best.values().stream().filter(r -> r == 0).count();
        int detected = (int) best.values().stream().filter(r -> r == 1).count();
        int blind = (int) best.values().stream().filter(r -> r == 2).count();
        return new LearnerTotals(name, mastered, detected, blind);
    }

    /** 0 mastered, 1 detected not corrected, 2 blind spot (docs/modules/reports-and-classes.md section 2). */
    private static int rank(String outcome) {
        return switch (outcome) {
            case "SPOTTED_AND_FIXED" -> 0;
            case "SPOTTED_NOT_FIXED" -> 1;
            default -> 2;
        };
    }

    private static boolean spotted(String outcome) {
        return "SPOTTED_AND_FIXED".equals(outcome) || "SPOTTED_NOT_FIXED".equals(outcome);
    }

    /** Integer percent, rounded half up on the server (docs/modules/reports-and-classes.md section 4). */
    static int percent(long part, long whole) {
        return BigDecimal.valueOf(part * 100).divide(BigDecimal.valueOf(whole), 0, RoundingMode.HALF_UP).intValue();
    }

    private String joinCode() {
        StringBuilder code = new StringBuilder(CODE_LENGTH);
        for (int i = 0; i < CODE_LENGTH; i++) {
            code.append(CODE_ALPHABET.charAt(random.nextInt(CODE_ALPHABET.length())));
        }
        return code.toString();
    }

    /** {@code ClassMisconceptionStat}. */
    record Stat(UUID misconceptionId, String title, Misconceptions.TopicSummary topic, int plays, int spottedPercent,
            int fixedPercent) {
    }

    /** {@code ClassLearnerResult}. */
    record LearnerTotals(String displayName, int mastered, int detectedNotCorrected, int blindSpots) {
    }

    record Report(UUID classId, int memberCount, int consentingMemberCount, List<Stat> misconceptions,
            List<LearnerTotals> learners) {
    }
}
