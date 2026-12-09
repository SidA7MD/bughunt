# ADR 0009 · Modular monolith on the team's stack

- Status: accepted
- Date: 2026-12-09

## Context

Bug Hunt must be built in 7 days by a team that already ships Spring Boot (Mauri Service), with long-lived SSE streams and many requests waiting on a slow AI provider.

## Options considered

| Option | Benefit | Cost |
| --- | --- | --- |
| Modular monolith, Spring Boot | One deployable, local transactions, the team already ships it (Mauri Service), virtual threads for SSE and waiting on the AI | JVM memory |
| Node.js (NestJS) | Same language as the web app | New stack for the team in a 7-day build |
| Python (FastAPI) | Rich AI libraries | New stack; the AI part is a few HTTP calls |

## Decision

modular monolith on Spring Boot, Engine module without database access.

## Consequences

- The Engine module has no database access, which makes 'no AI call in a transaction' structural.
- Boundaries checked in CI with Spring Modulith and ArchUnit.

## Measures

- Tap-to-reply p95; memory use of the application.
