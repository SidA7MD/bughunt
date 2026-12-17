# Build phases

Phases are ordered by **dependencies** and closed by **verifiable exit criteria**. No phase has a duration: a phase is done when all its criteria are proven, not when a date arrives. Each operation's `x-phase` says where it is built; `references/operation-index.md` lists them.

## Overview

```mermaid
flowchart TB
  P1["1 Foundations and cross-cutting"] --> P2["2 Identity and realtime"]
  P2 --> P3["3 Hunt core loop"]
  P3 --> P4["4 Hints, debrief, report"]
  P4 --> P5["5 Instructors: misconceptions and classes"]
  P4 --> P6["6 Administration"]
  P5 --> P6
  P6 --> P7["7 Hardening and demo"]
```

Phase 3 is the demo. If the team must stop early, stopping after phase 4 still gives a complete product for the jury: play, debrief, report.

## Three work streams

| Stream | Works against | Integrates |
| --- | --- | --- |
| Backend | The contract, a real PostgreSQL in containers, a stub LLM adapter | Merge to `development`, automatic deployment to staging |
| Web application | The Prism mock generated from the contract, from phase 1 | Against staging when the backend phase is merged |
| Prompts and evaluations | `evals/` with the real provider | Through the worker in phase 3 |

The front end is never blocked by the backend: it builds on the mock, then switches to staging without code changes (same contract, same generated client).

## Phase 1 · Foundations and cross-cutting

Content: repository with protected `main` and `development`, the `api/` and `tools/` of this folder, CI gates, error handler, idempotency filter, rate limits, `getAppConfig`, `listSubjects`, `listTopics`, seed catalogue, Prism mock running.

Exit criteria:

- A direct push to `main` or `development` is refused.
- Every CI gate has been seen failing on a faulty case, then passing.
- The web application calls `getAppConfig` on the mock and shows it in Arabic (RTL), French and English.
- An unknown request field gives `400 VALIDATION_FAILED` with `NOT_ALLOWED`.

## Phase 2 · Identity and realtime

Content: e-mail code sign-in, tokens, refresh rotation, sessions, account deletion, `user_feed`, SSE, `sync`.

Exit criteria:

- Refresh reuse revokes the session (test); grace window returns the same pair (test).
- A signal written in a rolled-back transaction is never delivered (test).
- Resume with `Last-Event-ID` after a forced disconnect loses nothing (test).

## Phase 3 · Hunt core loop

Content: `createHunt`, turns, diagnoses, abandonment, worker and outbox, student prompt v1, judge, leak guard, `evals/` for the seed misconceptions.

Exit criteria:

- The leak property test passes over every pre-resolution state.
- The red-team evaluation set never yields a belief.
- 20 concurrent turns on one hunt: one accepted (test).
- p95 from 202 to `turn.completed` under 6 s on staging with the real provider.
- A full hunt is played on staging from start to AHA in each language.

## Phase 4 · Hints, debrief, report

Content: `createHint`, `getHuntDebrief`, scoring, `flagTurn`, `getMyReport`, expiry task.

Exit criteria:

- Scoring table test green.
- Report shows the three results correctly after scripted hunts.
- An expired hunt resolves with the right outcome and signals.

## Phase 5 · Instructors

Content: misconception authoring, submission, trial hunts, classes, memberships, class report.

Exit criteria:

- An instructor writes a misconception from a real course, plays it as a trial and submits it.
- Class report privacy tests green (5-play threshold, consent).

## Phase 6 · Administration

Content: administration host behind Access, review queue and decisions, turn flags, accounts, settings, audit chain.

Exit criteria:

- Every write has its audit entry in the same transaction (test).
- Two-person rule enforced (test).
- Settings change does not alter running hunts (test).

## Phase 7 · Hardening and demo

Content: load test of the hunt loop, dynamic security scan on staging, jury demo account behind `judgeDemo`, seeded misconceptions in the three languages, demo script.

Exit criteria:

- Load test: 100 concurrent learners playing, error rate under 1 %, quotas holding.
- ~~`judgeDemo` on: demo account works; off: it does not.~~ Void under ADR 0013: the jury signs in with any address, so the flag has nothing to switch.
- The demo script is rehearsed on the production build, network throttled to 3G.
