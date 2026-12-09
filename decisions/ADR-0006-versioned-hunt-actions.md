# ADR 0006 · Versioned hunt actions, never deferred

- Status: accepted
- Date: 2026-12-09

## Context

A learner may keep two tabs, lose the network, or tap after the hunt changed. An action must never land on a state the learner did not see.

## Options considered

| Option | Benefit | Cost |
| --- | --- | --- |
| `huntVersion` in every action, no offline queue | No turn on a resolved or changed hunt | The learner sometimes repeats an action |
| Last write wins | Simple | Turns sent to a hunt already abandoned in another tab |
| Offline action queue | Apparent comfort | Actions replayed late on a hunt that expired |

## Decision

Every hunt action carries `huntVersion`; the server compares under lock and answers 409 `HUNT_VERSION_MISMATCH`. Only immediate retries with the same idempotency key are allowed.

## Consequences

- `allowedActions` is computed by the server.
- The application reloads the hunt on any 409.

## Measures

- Count of `HUNT_VERSION_MISMATCH`; concurrency tests nightly.
