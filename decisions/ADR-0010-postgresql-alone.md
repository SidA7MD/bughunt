# ADR 0010 · PostgreSQL alone

- Status: accepted
- Date: 2026-12-09

## Context

The system needs data, an outbox, a per-user feed, idempotency keys and quota counters, all consistent with each other.

## Options considered

| Option | Benefit | Cost |
| --- | --- | --- |
| PostgreSQL for data, outbox, feed, quotas, idempotency | One system to run, transactional everything, `LISTEN/NOTIFY` | Must be tuned well |
| PostgreSQL plus Redis | Fast counters and pub/sub | Two sources of truth, more to run |

## Decision

PostgreSQL alone until a measured need.

## Consequences

- Rate limits and quotas live in PostgreSQL counters.
- Redis is added only on a measured need.

## Measures

- Database CPU and connection count at peak.
