# ADR 0005 · The server returns codes, not screen text

- Status: accepted
- Date: 2026-12-09

## Context

Three interface languages, and a judge whose free text could leak the answer.

## Options considered

| Option | Benefit | Cost |
| --- | --- | --- |
| Codes translated by the application | Consistent wording in three languages, no leak through explanations | Translation keys to maintain |
| Server-produced text | Fewer client keys | Language mixing, and the judge's text becomes a leak channel |

## Decision

Errors, states, reactions, verdict feedback and event types are codes. Exceptions: catalogue names, student replies, hint text and the revealed misconception, which are authored or generated content.

## Consequences

- A missing translation key fails the application's CI.

## Measures

- Untranslated code occurrences in logs: zero.
