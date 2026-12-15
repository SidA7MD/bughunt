# Module Hunts

The game itself: start a hunt, teach the AI student, name its wrong belief, fix it, get the debrief. The most sensitive rule of the product lives here: **the hidden misconception is never visible before resolution** (BR-02, ADR 0002).

## 1. Operations

| operationId | Role | Effect |
| --- | --- | --- |
| `createHunt` | Learner, instructor | Draws a published misconception, builds the persona, fixes S-01 to S-03 for this hunt |
| `listMyHunts`, `getHunt` | Owner | State, budgets, hints and their cost, `allowedActions`, `version` |
| `createTurn` | Owner | Queues the student's reply; 202 then `turn.completed` |
| `listTurns`, `getTurn` | Owner | Conversation |
| `createDiagnosis` | Owner | Queues the judge's verdict; 202 then `diagnosis.evaluated` |
| `getDiagnosis` | Owner | Verdict and feedback code |
| `createHint` | Owner | Next authored hint, at S-06 points |
| `abandonHunt` | Owner | Reveals and resolves: ABANDONED, or SPOTTED_NOT_FIXED from CORRECTING |
| `getHuntDebrief` | Owner | Misconception, symptom turns, diagnoses, score; 409 before resolution |
| `flagTurn` | Owner | Reports a bad reply |

## 2. State machine

```mermaid
stateDiagram-v2
  [*] --> ACTIVE: createHunt
  ACTIVE --> CORRECTING: diagnosis MATCH
  ACTIVE --> REVEALED: last attempt missed, or turn budget spent (MISSED)
  ACTIVE --> REVEALED: abandonHunt (ABANDONED)
  ACTIVE --> EXPIRED: S-04 without activity (MISSED)
  CORRECTING --> SOLVED: judge says corrected, reply shows AHA (SPOTTED_AND_FIXED)
  CORRECTING --> REVEALED: turn budget spent (SPOTTED_NOT_FIXED)
  CORRECTING --> REVEALED: abandonHunt (SPOTTED_NOT_FIXED)
  CORRECTING --> EXPIRED: S-04 without activity (SPOTTED_NOT_FIXED)
  SOLVED --> [*]
  REVEALED --> [*]
  EXPIRED --> [*]
```

Outcome in parentheses. An abandonment in CORRECTING keeps the credit for spotting: the learner did find the belief.

## 3. Rules

- **One pending evaluation**: while a turn or diagnosis is PENDING, any other turn or diagnosis gets `HUNT_BUSY`. Hints and abandonment remain possible; abandonment discards the pending result.
- **Version on every action**: turns, diagnoses, hints and abandonment carry `huntVersion`; a stale one gets `HUNT_VERSION_MISMATCH` (ADR 0006).
- **Budgets fixed at creation**: `turnLimit`, `diagnosisAttemptLimit`, `hintLimit` and the hint penalty are copied from settings when the hunt is created. A settings change never alters a running hunt.
- **What counts**: a FAILED turn does not use the turn budget; a FAILED diagnosis does not use an attempt.
- **No diagnosis in CORRECTING**: `DIAGNOSIS_ALREADY_MATCHED`. Only teaching turns, hints and abandonment.
- **`allowedActions`** is computed by the server for the caller. The interface shows only these buttons and never recomputes the rule.
- **Inactivity**: `expiresAt` moves with each turn, diagnosis or hint. A scheduled task resolves hunts past it as `EXPIRED`.
- **Hints**: a hunt offers at most `hintLimit` hints and never more than its misconception's authored hints (one to three). They are revealed level by level, each at the hunt's penalty (S-06 fixed at creation). A hint changes the hunt: `version` grows. It stays possible while a turn or diagnosis is pending and in CORRECTING.
- **Order of checks for `createHint`**: ownership (`NOT_FOUND`), status (`HUNT_NOT_ACTIVE`), version (`HUNT_VERSION_MISMATCH`), hints left (`HINT_LIMIT_REACHED`).
- **Flags**: only a COMPLETED turn can be reported (`TURN_NOT_COMPLETED`), once per learner and turn (`TURN_ALREADY_FLAGGED`), in any hunt state, resolved included.
- **Order of checks for `createTurn`**: ownership (`NOT_FOUND`), status (`HUNT_NOT_ACTIVE`), version (`HUNT_VERSION_MISMATCH`), pending job (`HUNT_BUSY`), daily quota (`DAILY_TURN_QUOTA_REACHED`), content screening (`MESSAGE_REJECTED`).
- **Order of checks for `createHunt`**: class membership if `classId` (`NOT_FOUND`), unresolved hunts (`ACTIVE_HUNT_LIMIT_REACHED`), daily quota (`DAILY_HUNT_QUOTA_REACHED`), available misconception (`TOPIC_NOT_AVAILABLE`).

## 4. What each response may contain

| Data | ACTIVE | CORRECTING | SOLVED, REVEALED, EXPIRED |
| --- | --- | --- | --- |
| Student replies | Yes | Yes | Yes |
| Hints revealed | Yes | Yes | Yes |
| Diagnosis verdict and feedback code | Yes | Yes | Yes |
| `Hunt.misconception` | **null** | **null** | Yes |
| `Hunt.score` | null | null | Yes |
| Debrief (`symptomTurnNumbers`, correction turn) | 409 | 409 | Yes |

In CORRECTING the learner has already named the belief, yet the authored text stays hidden: it holds `correctConception`, which would hand over the fix.

The debrief lists only evaluated diagnoses (a FAILED one has no verdict). Its `recommendedTopicIds` are the first five of the learner report's (`modules/reports-and-classes.md` section 2), so the debrief and the report never disagree.

## 5. Scoring (`scoringVersion: 1`)

Computed once, at resolution, in the resolution transaction.

| Part | Value |
| --- | --- |
| `findPoints` | 100 for a MATCH on attempt 1, 80 on attempt 2, 60 on attempt 3, then 50; 0 if never matched |
| `fixPoints` | 50 if SOLVED, else 0 |
| `hintPenalty` | Hints revealed × the hunt's hint penalty (S-06 at creation) |
| `efficiencyBonus` | 2 × turns left in the budget, only if SOLVED |
| `points` | `max(0, findPoints + fixPoints − hintPenalty + efficiencyBonus)` |

The formula is part of the contract's documented behaviour. Changing it creates `scoringVersion: 2`; stored scores keep their version.

## 6. Events

| Action | Events |
| --- | --- |
| `createTurn` completes | `turn.completed` or `turn.failed`; `hunt.resolved` and `report.updated` if it resolved the hunt |
| `createDiagnosis` completes | `diagnosis.evaluated`; `hunt.resolved` and `report.updated` on the last missed attempt |
| `abandonHunt` | `hunt.resolved`, `report.updated` |
| Expiry task | `hunt.expired`, `report.updated` |
| `flagTurn` | `admin.turn_flagged` to administrators |

TRIAL hunts never emit `report.updated`.

## 7. Required tests

- State machine: every forbidden transition refused with the right code.
- Leak: for every hunt state before resolution, `getHunt`, `listTurns`, `getTurn`, `getDiagnosis`, every error body and every signal contain no field or substring of the misconception (title, belief, correct conception). Run as a property test over random hunts.
- Budgets: the last turn resolves with the right outcome from ACTIVE and from CORRECTING; FAILED turns and diagnoses do not count.
- Version: stale `huntVersion` refused on each action.
- Concurrency and idempotency: section 3.5 of `04-idempotency-and-concurrency.md`.
- Settings changed during a hunt: the hunt keeps its own limits.
- Scoring: table-driven test over attempts, hints and turns left.
