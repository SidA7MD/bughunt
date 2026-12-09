# ADR 0004 · SSE signals without content

- Status: accepted
- Date: 2026-12-09

## Context

The learner must see the reply as soon as it is ready. Networks are unstable; Cloudflare sits in front.

## Options considered

| Option | Benefit | Cost |
| --- | --- | --- |
| SSE signals and REST reloads | Plain HTTP, standard auth, exact resume with `Last-Event-ID`, several instances with `LISTEN/NOTIFY` | One extra GET per signal |
| WebSocket | Two-way | More protocol and authorisation to secure; a broker for several instances |
| Polling only | Very simple | Latency and load |

## Decision

SSE for server-to-client signals; every action through REST. One feed per account written in the business transaction; `GET /v1/sync` catches up.

## Consequences

- Signals carry ids and versions only: never text, scores or misconception content.
- Keep-alive every 20 seconds; stream closed when the token expires.

## Measures

- Reconnection rate, commit-to-delivery delay.
