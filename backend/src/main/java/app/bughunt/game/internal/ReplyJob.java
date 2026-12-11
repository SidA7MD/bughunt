package app.bughunt.game.internal;

import app.bughunt.catalog.Misconceptions;
import app.bughunt.engine.Engine;
import app.bughunt.engine.HiddenBelief;
import app.bughunt.engine.StudentContext;
import app.bughunt.engine.TurnResult;
import app.bughunt.platform.OutboxJobHandler;
import app.bughunt.realtime.EventType;
import app.bughunt.realtime.Feed;
import app.bughunt.realtime.ResourceType;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * {@code GENERATE_REPLY} (docs/05-ai-student-engine.md section 2): read the hunt, call the engine with no transaction
 * open, then write the result in a short transaction that locks the hunt and checks the turn is still the pending one.
 * A late result for a hunt resolved meanwhile is discarded (docs/04 section 3.4).
 */
@Component
class ReplyJob implements OutboxJobHandler {

    private final Hunts hunts;
    private final Turns turns;
    private final Misconceptions misconceptions;
    private final Engine engine;
    private final Resolution resolution;
    private final Feed feed;
    private final TransactionTemplate transactions;
    private final Clock clock;

    ReplyJob(Hunts hunts, Turns turns, Misconceptions misconceptions, Engine engine, Resolution resolution, Feed feed,
            PlatformTransactionManager transactionManager, Clock clock) {
        this.hunts = hunts;
        this.turns = turns;
        this.misconceptions = misconceptions;
        this.engine = engine;
        this.resolution = resolution;
        this.feed = feed;
        this.transactions = new TransactionTemplate(transactionManager);
        this.clock = clock;
    }

    @Override
    public String kind() {
        return HuntActions.GENERATE_REPLY;
    }

    @Override
    public void handle(Job job) {
        Jobs.Ids ids = Jobs.parse(job.payload());
        Optional<Hunts.Hunt> found = hunts.find(ids.huntId());
        if (found.isEmpty()) {
            return;
        }
        Hunts.Hunt hunt = found.get();
        Optional<Turns.Turn> turn = turns.find(hunt.id(), ids.itemId());
        if (turn.isEmpty() || !stillPending(hunt, turn.get())) {
            return;
        }
        TurnResult result = engine.reply(context(hunt, turn.get()));
        transactions.executeWithoutResult(status -> write(ids, hunt.status(), result));
    }

    /** The last attempt failed (the worker died or the write kept failing): the turn fails and does not count. */
    @Override
    public void exhausted(Job job) {
        Jobs.Ids ids = Jobs.parse(job.payload());
        transactions.executeWithoutResult(status -> hunts.lock(ids.huntId()).ifPresent(hunt ->
                write(ids, hunt.status(), new TurnResult.Failed("GENERATION_FAILED", null))));
    }

    private void write(Jobs.Ids ids, String expectedStatus, TurnResult result) {
        Optional<Hunts.Hunt> locked = hunts.lock(ids.huntId());
        Optional<Turns.Turn> turnRow = turns.lock(ids.itemId());
        if (locked.isEmpty() || turnRow.isEmpty()) {
            return;
        }
        Hunts.Hunt hunt = locked.get();
        Turns.Turn turn = turnRow.get();
        if (!stillPending(hunt, turn) || !hunt.status().equals(expectedStatus)) {
            return;
        }
        Instant now = clock.instant();
        int version;
        if (result instanceof TurnResult.Completed completed) {
            turns.complete(turn.id(), completed.text(), completed.reaction(), hunt.language(),
                    completed.showsSymptom(), completed.promptVersion(), now);
            hunts.countCompletedTurn(hunt.id(), turn.number(), completed.showsSymptom());
            int turnsUsed = hunt.turnCount() + 1;
            if (completed.corrected()) {
                hunts.setCorrectionTurn(hunt.id(), turn.number());
                version = resolution.resolve(hunt, "SOLVED", "SPOTTED_AND_FIXED", turnsUsed, now);
            } else if (turnsUsed >= hunt.turnLimit()) {
                version = resolution.resolve(hunt, "REVEALED", Resolution.budgetOutcome(hunt.status()), turnsUsed,
                        now);
            } else {
                version = hunts.clearPending(hunt.id(), now);
            }
            feed.publish(hunt.learnerId(), EventType.TURN_COMPLETED, ResourceType.TURN, turn.id(), hunt.id(), version);
        } else {
            TurnResult.Failed failed = (TurnResult.Failed) result;
            turns.fail(turn.id(), failed.failureCode(), failed.promptVersion(), now);
            version = hunts.clearPending(hunt.id(), now);
            feed.publish(hunt.learnerId(), EventType.TURN_FAILED, ResourceType.TURN, turn.id(), hunt.id(), version);
        }
    }

    private StudentContext context(Hunts.Hunt hunt, Turns.Turn turn) {
        Misconceptions.Misconception m = misconceptions.find(hunt.misconceptionId()).orElseThrow();
        Misconceptions.LocalizedText names = misconceptions.topics(List.of(hunt.topicId())).get(hunt.topicId()).names();
        String topic = switch (hunt.language()) {
            case "ar" -> names.ar();
            case "fr" -> names.fr();
            default -> names.en();
        };
        List<StudentContext.Exchange> history = turns.completedBefore(hunt.id(), turn.number()).stream()
                .map(t -> new StudentContext.Exchange(t.learnerMessage(), t.replyText()))
                .toList();
        return new StudentContext(
                new HiddenBelief(m.title(), m.wrongBelief(), m.correctConception(), m.whyTempting(), m.symptoms()),
                topic, hunt.language(), hunt.codeSwitching(), hunt.difficulty(), hunt.personaName(),
                "CORRECTING".equals(hunt.status()), history, turn.learnerMessage());
    }

    private static boolean stillPending(Hunts.Hunt hunt, Turns.Turn turn) {
        return "PENDING".equals(turn.status()) && !hunt.resolved() && turn.id().equals(hunt.pendingJobId());
    }
}
