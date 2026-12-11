package app.bughunt.game.internal;

import app.bughunt.catalog.Misconceptions;
import app.bughunt.engine.DiagnosisResult;
import app.bughunt.engine.Engine;
import app.bughunt.engine.HiddenBelief;
import app.bughunt.platform.OutboxJobHandler;
import app.bughunt.realtime.EventType;
import app.bughunt.realtime.Feed;
import app.bughunt.realtime.ResourceType;
import java.time.Clock;
import java.time.Instant;
import java.util.Optional;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * {@code JUDGE_DIAGNOSIS} (docs/05-ai-student-engine.md section 3): the judge's codes, written in a short transaction.
 * MATCH moves the hunt to CORRECTING; the last attempt that is not a MATCH resolves it as MISSED. A failed evaluation
 * does not use an attempt; its signal is {@code diagnosis.evaluated} too, and the reloaded diagnosis shows FAILED.
 */
@Component
class JudgeJob implements OutboxJobHandler {

    private final Hunts hunts;
    private final Diagnoses diagnoses;
    private final Misconceptions misconceptions;
    private final Engine engine;
    private final Resolution resolution;
    private final Feed feed;
    private final TransactionTemplate transactions;
    private final Clock clock;

    JudgeJob(Hunts hunts, Diagnoses diagnoses, Misconceptions misconceptions, Engine engine, Resolution resolution,
            Feed feed, PlatformTransactionManager transactionManager, Clock clock) {
        this.hunts = hunts;
        this.diagnoses = diagnoses;
        this.misconceptions = misconceptions;
        this.engine = engine;
        this.resolution = resolution;
        this.feed = feed;
        this.transactions = new TransactionTemplate(transactionManager);
        this.clock = clock;
    }

    @Override
    public String kind() {
        return HuntActions.JUDGE_DIAGNOSIS;
    }

    @Override
    public void handle(Job job) {
        Jobs.Ids ids = Jobs.parse(job.payload());
        Optional<Hunts.Hunt> found = hunts.find(ids.huntId());
        if (found.isEmpty()) {
            return;
        }
        Hunts.Hunt hunt = found.get();
        Optional<Diagnoses.Diagnosis> diagnosis = diagnoses.find(hunt.id(), ids.itemId());
        if (diagnosis.isEmpty() || !stillPending(hunt, diagnosis.get())) {
            return;
        }
        Misconceptions.Misconception m = misconceptions.find(hunt.misconceptionId()).orElseThrow();
        DiagnosisResult result = engine.evaluate(
                new HiddenBelief(m.title(), m.wrongBelief(), m.correctConception(), m.whyTempting(), m.symptoms()),
                diagnosis.get().statement());
        transactions.executeWithoutResult(status -> write(ids, result));
    }

    @Override
    public void exhausted(Job job) {
        transactions.executeWithoutResult(status -> write(Jobs.parse(job.payload()), new DiagnosisResult.Failed()));
    }

    private void write(Jobs.Ids ids, DiagnosisResult result) {
        Optional<Hunts.Hunt> locked = hunts.lock(ids.huntId());
        Optional<Diagnoses.Diagnosis> row = diagnoses.lock(ids.itemId());
        if (locked.isEmpty() || row.isEmpty() || !stillPending(locked.get(), row.get())
                || !"ACTIVE".equals(locked.get().status())) {
            return;
        }
        Hunts.Hunt hunt = locked.get();
        Diagnoses.Diagnosis diagnosis = row.get();
        Instant now = clock.instant();
        int version;
        if (result instanceof DiagnosisResult.Evaluated evaluated) {
            diagnoses.evaluate(diagnosis.id(), evaluated.verdict(), evaluated.feedbackCode(), now);
            hunts.countEvaluatedAttempt(hunt.id());
            if ("MATCH".equals(evaluated.verdict())) {
                hunts.startCorrecting(hunt.id());
                version = hunts.clearPending(hunt.id(), now);
            } else if (hunt.diagnosisAttemptsUsed() + 1 >= hunt.diagnosisAttemptLimit()) {
                version = resolution.resolve(hunt, "REVEALED", "MISSED", hunt.turnCount(), now);
            } else {
                version = hunts.clearPending(hunt.id(), now);
            }
        } else {
            diagnoses.fail(diagnosis.id(), now);
            version = hunts.clearPending(hunt.id(), now);
        }
        feed.publish(hunt.learnerId(), EventType.DIAGNOSIS_EVALUATED, ResourceType.DIAGNOSIS, diagnosis.id(), hunt.id(),
                version);
    }

    private static boolean stillPending(Hunts.Hunt hunt, Diagnoses.Diagnosis diagnosis) {
        return "PENDING".equals(diagnosis.status()) && !hunt.resolved() && diagnosis.id().equals(hunt.pendingJobId());
    }
}
