# ADR 0012 · One AI adapter, two model classes

- Status: accepted
- Date: 2026-12-09

## Context

The student speaks on every turn and must be fast; the judge decides scores and must be accurate; the provider may change.

## Options considered

| Option | Benefit | Cost |
| --- | --- | --- |
| Fast model for student and guard, stronger for judge | Fast replies, accurate scoring | Two models to evaluate |
| One strong model for everything | Simplest | Slower replies, higher cost |
| One fast model for everything | Cheapest | Judge mistakes change scores |

## Decision

two model classes behind one adapter, chosen by `evals/` results, provider replaceable.

## Consequences

- Model choice is confirmed by `evals/` before the demo and re-checked on every change.
- Prompt caching used where the provider offers it.

## Measures

- Judge agreement with human labels on the evaluation set; tap-to-reply p95; tokens per hunt.
