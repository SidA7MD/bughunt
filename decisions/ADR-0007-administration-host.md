# ADR 0007 · Administration on a separate host behind Cloudflare Access

- Status: accepted
- Date: 2026-12-09

## Context

The OWASP gate (`api5:2023-admin-security-unique`) flagged that administration endpoints used the same security as learner endpoints: a stolen learner token and a role bug would be one step from admin.

## Options considered

| Option | Benefit | Cost |
| --- | --- | --- |
| Separate host, Cloudflare Access verified by the server, ADMIN role | Two independent checks, MFA from Access, identity in audit | One more host to configure |
| Same host, ADMIN role only | Simplest | One authorisation bug exposes administration |

## Decision

`/v1/admin/*` answers only on `admin.{domain}`, requires both `bearerAuth` and `cloudflareAccess` in the contract, and the server verifies the Access token itself.

## Consequences

- An administrator cannot change their own roles or status.
- Step-up confirmation for sensitive writes is deferred (accepted risk in `docs/07-security.md`).

## Measures

- Spectral OWASP rules green without override on admin paths.
