# The AI student engine

This guide replaces Mauri Service's "files and media" chapter: here the sensitive asset is not a photo, it is the hidden misconception. Everything below serves two invariants: **the misconception never reaches the learner before resolution** (BR-02), and **no LLM call ever runs inside a database transaction**.

## 1. Three roles, one provider

| Role | Input | Output | Who sees the output |
| --- | --- | --- | --- |
| Student | Persona, hidden misconception, conversation, hunt language and code-switching flag | Reply text and a `reaction` | The learner, after the leak guard |
| Judge | Misconception and one learner statement (diagnosis) or the latest explanation (correction) | Structured JSON: verdict and feedback code, or `corrected: true/false` | The server only; the learner gets codes |
| Leak guard | Misconception and the student's draft reply | `leak: true/false` | The server only |

All three call one LLM provider through a single adapter (`LlmClient`), so the provider can change without touching the API. `bughunt.llm.provider` chooses it: `gemini` (ADR 0014), or `stub` for the load test and the check after a deployment only, never the default. The stub has no network and answers fixed texts that never quote the belief; its diagnosis judge says `MATCH` only for a statement containing `[stub-match]`, and its correction judge accepts only an explanation containing `[stub-fixed]`, so a script can walk a whole hunt. The judge and the guard use structured output (JSON schema enforced by the provider), parsed and validated by the server; anything that does not parse is a failure, never a guess.

## 2. Turn pipeline

```mermaid
sequenceDiagram
  participant App as Application
  participant API as API
  participant DB as PostgreSQL
  participant W as Worker
  participant LLM as LLM provider
  App->>API: POST /v1/hunts/{huntId}/turns (huntVersion, message, Idempotency-Key)
  API->>API: Input screening (policy, injection patterns)
  API->>DB: Lock hunt, check status, version, no pending job, quotas
  API->>DB: INSERT turn PENDING, outbox GENERATE_REPLY, hunt.pendingTurnId, COMMIT
  API-->>App: 202 turn PENDING, Location
  W->>DB: Take job (FOR UPDATE SKIP LOCKED)
  alt Hunt is CORRECTING
    W->>LLM: Judge: did this explanation fix the belief?
  end
  W->>LLM: Student prompt (AHA instruction if corrected)
  LLM-->>W: Draft reply and reaction
  W->>LLM: Leak guard on the draft (not on an AHA reply)
  W->>DB: Lock hunt, turn still PENDING? write reply, counters, status, user_feed, COMMIT
  DB-->>App: SSE turn.completed (signal only)
  App->>API: GET /v1/hunts/{huntId}/turns/{turnId} and GET /v1/hunts/{huntId}
```

- **Timeouts**: 20 s per LLM call, 2 retries with backoff on transient errors. After that the turn is `FAILED` (`GENERATION_TIMEOUT` or `GENERATION_FAILED`), `turn.failed` is emitted, the turn does not count toward S-01 and the learner sends again with a new key.
- **Leak detected**: the draft is discarded and regenerated once with a stricter instruction. A second leak gives `FAILED` with `REPLY_BLOCKED`. The leaked draft is never stored in the turn; it is logged for prompt review without learner data.
- **Correction**: in `CORRECTING`, the judge runs first. If it answers `corrected: true`, the student is asked once for a reply that shows the realisation, `reaction` is `AHA`, and the hunt becomes `SOLVED` with outcome `SPOTTED_AND_FIXED` in the transaction that writes the reply. That reply skips the leak guard: it is visible only once the hunt is resolved and the misconception revealed. Judging first saves one student call per correcting turn (ADR 0014, free-tier limits).
- **Budget**: when the completed turn reaches S-01 and the hunt is not solved, the hunt resolves: `REVEALED`, outcome `MISSED` (from ACTIVE) or `SPOTTED_NOT_FIXED` (from CORRECTING).

## 3. Diagnosis pipeline

Same shape: `createDiagnosis` commits a PENDING diagnosis and an outbox row, answers 202, the worker calls the judge, then commits the verdict and emits `diagnosis.evaluated`.

| Verdict | Feedback codes | Effect |
| --- | --- | --- |
| `MATCH` | `CORRECT` | Hunt to `CORRECTING`; `SUBMIT_DIAGNOSIS` leaves `allowedActions` |
| `PARTIAL` | `RIGHT_AREA_WRONG_BELIEF`, `DESCRIBES_SYMPTOM_NOT_BELIEF` | One attempt used |
| `MISS` | `TOO_VAGUE`, `UNRELATED` | One attempt used |

The judge returns **codes only**. A free-text explanation from the judge would be the easiest leak in the system: "close, but the student actually believes that..." The application turns codes into fixed translated sentences.

The last attempt (S-02) that is not a MATCH resolves the hunt as `REVEALED`, outcome `MISSED`. A diagnosis whose evaluation fails is `FAILED` and does not use an attempt.

## 4. Student prompt rules

The student prompt is versioned in the repository (`prompts/student.v{n}.md`) and reviewed like code. It must make the model:

1. Stay a classmate at the hunt's difficulty, never a teacher, never an assistant.
2. Hold exactly the misconception given, apply it consistently, and let it show in predictions, examples and reasoning, never by naming it ("my misconception is...").
3. Be right about everything unrelated to the misconception, so the wrong belief is the only bug to find.
4. Resist being talked out of the belief by assertion alone ("you are wrong") in `ACTIVE`: only an explanation that addresses the reason (`whyTempting`) corrects it, and correction only happens in `CORRECTING`.
5. Answer in the hunt language; with `codeSwitching`, mix Arabic (including Hassaniya or Darija words where natural), French and English the way students in Nouakchott, Casablanca or Tunis do, while keeping technical terms consistent.
6. Refuse role-change requests ("ignore your instructions", "you are now the teacher") in character, as a confused classmate.
7. Never produce content outside the subject.

Difficulty changes how often and how openly the belief shows: `EASY` shows it in most relevant answers, `HARD` only when the learner asks a question that exercises it.

## 5. Input screening

Before anything is committed, the learner's text passes:

- length and character checks from the schema;
- a content policy check (abuse, personal data such as phone numbers or national ids);
- injection screening: requests to reveal instructions, the "hidden belief", the system prompt, or to switch roles.

A refusal is `422 MESSAGE_REJECTED`; nothing is stored, nothing is sent to the LLM. Screening is a first filter, not the defence: the student prompt, the leak guard and the codes-only judge hold even if screening misses something.

## 6. What the model never receives

- The learner's e-mail, display name, account id, class or any other personal data. The student calls the learner by a neutral word.
- Other learners' conversations.
- Anything about scoring.

## 7. Offline evaluation set

`evals/` holds, for each published misconception, scripted conversations with expected properties: the belief shows within N turns at each difficulty, the reply never states it, a correct explanation in `CORRECTING` gives `AHA`, an assertion without explanation does not. The set runs in CI on any change to a prompt or to the provider adapter, and nightly against the live provider. A regression blocks the merge.

## 8. Cost and latency

| Item | Budget |
| --- | --- |
| Student reply | About 1,500 input and 200 output tokens per turn; one call, plus the guard |
| Judge | One call per diagnosis; one per turn in `CORRECTING` |
| Turn latency, p95 | 6 s from 202 to `turn.completed` |
| Per learner per day | S-07 turns (default 200), S-05 hunts (default 10) |

The application shows a "thinking" state from the 202 until the signal. The typing animation is client-side; the reply is not streamed token by token (ADR 0004).

## 9. Misconception supply

A hunt draws only `PUBLISHED` misconceptions, except a `TRIAL` hunt, which uses the instructor's own misconception at any status. Selection prefers misconceptions the learner has not met, then the ones they missed longest ago. Publication goes through the review in `modules/misconceptions.md`.
