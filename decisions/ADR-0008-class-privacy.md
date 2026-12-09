# ADR 0008 · Class results by consent and threshold

- Status: accepted
- Date: 2026-12-09

## Context

Instructors want to know their class's gaps; learners should not feel graded by a game they are learning with.

## Options considered

| Option | Benefit | Cost |
| --- | --- | --- |
| Aggregates with a minimum of 5 plays, individual totals only with consent, personal practice private | Useful to the instructor, safe for the learner | Less detail for instructors |
| Full individual visibility | Most detail | Learners avoid playing honestly; surveillance |
| No class reports | Simplest | Loses the university angle |

## Decision

Class hunts only count when started with the class id; aggregates hide misconceptions with fewer than 5 plays; per-learner totals only for consenting members; leaving withdraws at once.

## Consequences

- Conversations and diagnoses are never shown to instructors.

## Measures

- Privacy tests green; share of consenting members.
