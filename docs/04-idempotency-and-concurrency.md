# Idempotency and concurrency

Hackathon networks are bad: venue Wi-Fi, phone hotspots, a jury tapping twice. This document guarantees that a double tap, a lost response or two tabs never create two turns, use two diagnosis attempts, or send a message to a hunt the learner no longer sees.

## 1. Idempotency

### 1.1 Operations

Every operation marked `x-idempotent: true` requires `Idempotency-Key`: creating a hunt, a turn, a diagnosis, a hint, an abandonment, a flag, a class, a membership, a misconception, a submission, a trial hunt, a review decision, and account deletion. Exact list: `references/operation-index.md`, column "Idempotent".

This matters more than usual here: **a turn costs an LLM call and a slot of the turn budget**, a diagnosis costs an attempt. A duplicate is not just untidy, it changes the game.

### 1.2 Client rule

- A key is a UUID generated **when the user triggers the action** (the tap), not when the request is sent.
- The key stays with the action until its result is known, and is **reused unchanged** for any retry, including after a token refresh.
- A new intention (the learner edits the message and sends again) gets a new key.
- A key never serves two different operations.

### 1.3 Server algorithm

```mermaid
sequenceDiagram
  participant C as Client
  participant F as Idempotency filter
  participant M as Business service
  participant DB as PostgreSQL
  C->>F: POST with Idempotency-Key K
  F->>DB: Transaction 1: INSERT (account, K, body hash) IN_PROGRESS
  alt K exists with a response
    F-->>C: Stored response, Idempotent-Replayed: true
  else K exists, IN_PROGRESS
    F-->>C: 409 IDEMPOTENCY_REQUEST_IN_PROGRESS, Retry-After: 1
  else K exists, other body
    F-->>C: 422 IDEMPOTENCY_KEY_REUSED
  end
  F->>M: Transaction 2: business operation
  M->>DB: Effects, outbox rows, then UPDATE K: COMPLETED with status and body
  M->>DB: COMMIT (effects and response together)
  alt Business refusal: ROLLBACK of transaction 2
    F->>DB: Transaction 3: K COMPLETED with the refusal
  end
  F-->>C: Response
```

- Key scope: (account, key). Body hash: SHA-256 of method, path and canonical body.
- **Success**: the response is written in the same transaction as the effects. There is no instant where the operation is committed but its response is not.
- **Business refusal**: transaction 2 rolls back, transaction 3 stores the refusal. A retry gets the same refusal.
- **5xx before commit**: the key is released and the retry runs the operation again.
- **Key `IN_PROGRESS` for more than 60 seconds** (process stopped before commit): released. Safe, because `IN_PROGRESS` proves transaction 2 did not commit.
- Retention: 24 hours, then purge.

### 1.4 Asynchronous actions

`createTurn` and `createDiagnosis` answer 202. Their idempotent effect is the **creation of the PENDING turn or diagnosis and its outbox row**, committed with the stored 202 response. A replay returns the same 202 and the same turn id; it never queues a second LLM call. The worker's own retries are keyed by the turn id (section 3.4).

## 2. Optimistic concurrency on the client

### 2.1 `ETag` and `If-Match`

For PATCH (account, misconception, admin account, settings):

1. The read returns `ETag: "7"` (the resource version).
2. The change sends `If-Match: "7"`.
3. Changed meanwhile: `412 VERSION_MISMATCH`. The application reloads, shows the new values and lets the user choose again.
4. Without `If-Match`: `428 PRECONDITION_REQUIRED`.

### 2.2 Hunt version

Every hunt action carries `huntVersion` in its body (ADR 0006):

- The learner has the hunt open in version 9 and types a message.
- In another tab, they abandon the hunt: it moves to version 10, REVEALED.
- The first tab sends the turn with `huntVersion: 9`: the server answers `409 HUNT_VERSION_MISMATCH`. No message ever lands on a hunt the learner was not looking at.

`version` increases on every change of the hunt: turn completed, diagnosis evaluated, hint, status change.

## 3. Concurrency on the server

### 3.1 Global lock order

Any transaction that locks several rows does so in this order, without exception:

1. hunt;
2. turn or diagnosis of that hunt;
3. learner's daily quota counter;
4. class (member count).

A fixed order makes deadlocks between these operations impossible.

### 3.2 Settings

| Setting | Value |
| --- | --- |
| Isolation | `READ COMMITTED` with explicit `SELECT ... FOR UPDATE` |
| `lock_timeout` | 2 s on transactional paths |
| `statement_timeout` | 5 s |
| Deadlock detected | Transaction retried at most 3 times with random delay; safe thanks to idempotency |
| Network call in a transaction | Forbidden: LLM, e-mail and anything else go through the outbox after commit |

### 3.3 Last defences in the database

| Constraint | Guarantees |
| --- | --- |
| Partial unique index on turns `(hunt_id) WHERE status = 'PENDING'`, and the same on diagnoses, plus a check in the hunt row (`pending_job_id`) | One pending evaluation per hunt (`HUNT_BUSY`) |
| `UNIQUE (hunt_id, number)` on turns | No two turns with the same number |
| `UNIQUE (hunt_id, attempt_number)` on diagnoses | No attempt used twice |
| `UNIQUE (hunt_id, level)` on revealed hints | No hint paid twice |
| `UNIQUE (turn_id, reporter_id)` on flags | One flag per learner and turn |
| `UNIQUE (class_id, learner_id)` on memberships | One membership per class |
| `CHECK (turn_count <= turn_limit)`, `CHECK (diagnosis_attempts_used <= diagnosis_attempt_limit)` on hunts | Budgets never exceeded |
| `UNIQUE (outbox_job_key)` | One LLM call per turn and attempt |

### 3.4 Worker results

The worker that calls the LLM writes its result in a new transaction that locks the hunt, then checks that the turn is still `PENDING` and the hunt still in the state the job was created for. If the learner abandoned meanwhile, the result is discarded. A worker retry of the same job uses `outbox_job_key = turn:{turnId}:attempt:{n}` and can only complete the turn once.

### 3.5 Required tests

- 20 threads send turns to the same hunt at once (`CountDownLatch`): one 202, the others `HUNT_BUSY`, one outbox row.
- The same turn replayed 10 times with the same key: one turn, identical responses, `Idempotent-Replayed` on replays.
- Abandonment while a turn is pending: the late LLM result is discarded, turn count unchanged.
- Two diagnoses at once on the last attempt: one evaluation, the hunt resolves once.
- Class join from 50 learners when one seat is left: one member added, the others `CLASS_FULL`.
