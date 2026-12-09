# ADR 0003 · Asynchronous turns through an outbox

- Status: accepted
- Date: 2026-12-09

## Context

A reply needs one to three LLM calls of several seconds each. Holding a database transaction or an HTTP request open for that breaks under load and on mobile networks.

## Options considered

| Option | Benefit | Cost |
| --- | --- | --- |
| 202, PENDING turn, outbox, worker, signal | No network call in a transaction, retries without duplicates, one pending job per hunt | Client waits for a signal or polls |
| Synchronous 201 with the reply | Simplest client | Request held for up to 20 s; retries risk double calls; LLM call inside or around the transaction |
| Token streaming over SSE | Visible typing | Content in the signal channel, against ADR 0004; leak guard cannot check a reply before it is shown |

## Decision

`createTurn` and `createDiagnosis` commit a PENDING record and an outbox row, answer 202 with `Location`, and a worker calls the LLM outside any transaction, then commits the result and a signal.

## Consequences

- The client shows a thinking state; the typing animation is client-side.
- Worker jobs are keyed by turn id and attempt; a late result on an abandoned hunt is discarded.
- Polling `getTurn` every second, 30 times at most, is the fallback.

## Measures

- p95 from 202 to signal under 6 s; failed turn rate.
