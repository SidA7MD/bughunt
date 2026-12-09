# ADR 0011 · One small server behind Cloudflare Tunnel

- Status: accepted
- Date: 2026-12-09

## Context

The hackathon and the pilot need a cheap, controllable host with no exposed origin, where SSE buffering and timeouts can be tuned.

## Options considered

| Option | Benefit | Cost |
| --- | --- | --- |
| One VPS, production and staging isolated, Tunnel | Minimal cost, no inbound port | Single point of failure |
| Managed platform (PaaS) | Less operations | Less control of SSE buffering and timeouts; cost grows |

## Decision

one VPS for the hackathon and pilot; staging moves out at tier 1.

## Consequences

- Single point of failure accepted, RTO 2 hours, restore rehearsed.
- Staging moves to another machine at growth tier 1.

## Measures

- Monthly availability; measured restore time.
