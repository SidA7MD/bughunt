# ADR 0001 · API conventions

- Status: accepted
- Date: 2026-12-09

## Context

Several clients (web, mobile later, generated tests) and AI agents consume the API. A hackathon team changes fast and needs one reference that tools can check.

## Options considered

| Option | Benefit | Cost |
| --- | --- | --- |
| REST, OpenAPI 3.1 written before code | Readable contract, generated clients, lint and break detection in CI, mock server on day one | Writing discipline |
| GraphQL | Flexible queries | Harder caching, limits and per-field authorisation; screens are known |
| Contract derived from code | Less writing | Unstable contract, breaks found late |

## Decision

REST under `/v1`, OpenAPI 3.1 as source of truth, the Mauri Service conventions: camelCase, RFC 3339 UTC dates, UUIDv7, upper-case enums, RFC 9457 errors with a stable `code`, cursor pagination, `ETag` and `If-Match`, `Idempotency-Key`, actions as noun sub-resources. Scores and counts are integers.

## Consequences

- Extensions `x-roles`, `x-phase`, `x-requirements`, `x-error-codes`, `x-idempotent` mandatory, checked by Spectral and `verify_contract.py`.
- Additive changes only within `/v1`, checked by oasdiff.
- Every 201 has `Location` unless `x-location-exception` is declared; every request body and 2xx response has an example validated against its schema.
- 409 is used for conflicts with a resource's current state, 422 for requests that break a rule whatever the state.

## Measures

- Zero Spectral and Redocly warnings; zero oasdiff breaks.
