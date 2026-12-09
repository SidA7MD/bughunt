# API conventions

These rules apply to every operation. The contract `api/openapi.yaml` encodes them and CI checks them (Spectral, Redocly, `tools/verify_contract.py`). An exception needs an ADR.

## 1. Hosts and environments

| Environment | API | Administration | Access |
| --- | --- | --- | --- |
| Production | `https://api.{domain}/v1` | `https://admin.{domain}/v1/admin` | API public; administration behind Cloudflare Access |
| Staging | `https://staging-api.{domain}/v1` | same host, `/v1/admin` | Cloudflare Access for everything |
| Local mock | `http://127.0.0.1:4010/v1` | same | Prism, generated from the contract |

The domain is to be confirmed (`bughunt.app` is the placeholder). Routes `/v1/admin/*` answer only on the `admin` host; on the `api` host they return 404.

## 2. Versioning

- The major version is in the path: `/v1`.
- Inside a version only **additive changes** are allowed: new operation, new response field, new optional request field, new response enum value. CI refuses any break (oasdiff, level ERR).
- A break requires `/v2`, served next to `/v1` while installed applications still call `/v1`.
- A removed operation is first announced with `Deprecation` (RFC 9745) and `Sunset` (RFC 8594), at least 90 days before.
- Applications send `X-App-Platform` and `X-App-Version`. Below the minimum (`getAppConfig`), every operation answers `426 APP_VERSION_UNSUPPORTED`.
- The contract has its own number (`info.version`, SemVer): minor for an addition, patch for a clarification.

## 3. Resources and methods

- Plural nouns, lower case with hyphens: `/v1/hunts`, `/v1/me/class-memberships`.
- Path parameters in camelCase: `{huntId}`.
- A business action that is not a plain update is a **noun sub-resource created by POST**: `/diagnoses`, `/abandonment`, `/review-submissions`, `/review-decisions`. Never a verb in a path.
- Prefix `/v1/me/`: the caller's account. Prefix `/v1/instructor/`: resources owned by the calling instructor. Prefix `/v1/admin/`: administration host only.

| Method | Use | Body | Idempotent by nature |
| --- | --- | --- | --- |
| GET | Read, never any effect | No | Yes |
| PUT | Full replacement of a resource or setting | Yes | Yes |
| PATCH | Partial change, JSON Merge Patch (RFC 7396), `If-Match` required | Yes | No |
| POST | Creation or business action; `Idempotency-Key` required when it has a business effect | Depends | No, unless keyed |
| DELETE | Deletion or revocation | No | Yes |

## 4. Status codes

| Status | When |
| --- | --- |
| 200 | Read, or action that returns the changed resource |
| 201 | Creation, with `Location`. Exception only for a resource without its own read address, declared by `x-location-exception` with its reason (hint, turn flag, class membership). CI refuses a 201 with neither |
| 202 | Accepted for asynchronous processing (sign-in code, teaching turn, diagnosis), with `Location` when the result can be read |
| 204 | Success without content |
| 304 | `If-None-Match` matches |
| 400 | Invalid request: missing field, format, unknown field, unreadable JSON |
| 401 | Authentication missing, expired or invalid |
| 403 | Authenticated but not allowed (role, suspension) |
| 404 | Resource does not exist **or belongs to another account** |
| 409 | Conflict with the current state (hunt resolved, hunt changed, evaluation pending) |
| 412 | `If-Match` no longer matches |
| 422 | Valid request refused by a business rule (topic without misconception, content policy) |
| 426 | Application too old. Deliberate deviation from RFC 9110: no `Upgrade` header |
| 428 | `If-Match` missing |
| 429 | Rate limit or daily quota; `Retry-After` gives the wait |
| 500 | Unexpected error; `traceId` for support |
| 503 | Maintenance or dependency down (LLM provider included); `Retry-After` |

Choosing between 409 and 422: **409 when the request conflicts with the resource's current state**; **422 when the request itself breaks a rule** and would fail the same way against any state.

## 5. JSON

- UTF-8, `application/json` (`application/merge-patch+json` for PATCH). Request body limited to 64 KB (413 beyond, at the proxy).
- Property names in **camelCase**.
- **Responses**: every field of the schema is always present; no value is written `null`. The client never tests whether a key exists.
- **Requests**: an unknown field is refused (`400 VALIDATION_FAILED`, field code `NOT_ALLOWED`). In PATCH an absent field is unchanged and `null` clears it where the schema allows.
- **Client tolerance**: ignore unknown response fields; treat an unknown enum value as a neutral generic case, never crash.
- `additionalProperties: false` in responses is a **server guarantee** checked by contract tests, never a strict validation rule for clients.

## 6. Types

| Data | Representation | Example |
| --- | --- | --- |
| Identifier | UUIDv7 string | `0194b1c2-3d41-7f61-9c04-d4e5f6071801` |
| Date and time | RFC 3339 in UTC, `Z` suffix | `2026-12-09T13:30:00Z` |
| Date | ISO 8601 | `2026-12-01` |
| Enum | UPPER_SNAKE_CASE | `CORRECTING` |
| Language | Lower-case BCP 47 | `ar`, `fr`, `en` |
| Score, count, percentage | Integer, never a fraction | `"spottedPercent": 63` |
| Resource version | Increasing integer | `"version": 9` |

There is no money in Bug Hunt. Scores are integers so that no client ever rounds differently.

## 7. Pagination

- Cursor only: `?limit=20&cursor=...`. `limit` 20 by default, 50 at most.
- Response `{"items": [...], "nextCursor": "..."}`; `nextCursor` is `null` at the end.
- The cursor is opaque, signed by the server, valid 24 hours.
- Each list has a fixed order stated in its operation. No free sorting or filtering.

## 8. Headers

| Header | Direction | Rule |
| --- | --- | --- |
| `Authorization: Bearer <token>` | Request | Every authenticated operation |
| `Cf-Access-Jwt-Assertion` | Request | Added by Cloudflare Access on the administration host; verified by the server |
| `X-App-Platform`, `X-App-Version` | Request | Required on every operation |
| `Accept-Language` | Request | Language of server-produced text (e-mails) |
| `X-Request-Id` | Both | Correlation UUID, echoed or generated |
| `Idempotency-Key` | Request | See `04-idempotency-and-concurrency.md` |
| `If-Match`, `If-None-Match`, `ETag` | Both | Optimistic concurrency and cache |
| `X-Turnstile-Token` | Request | Sign-in code request |
| `RateLimit-Policy`, `RateLimit` | Response | Every response, structured fields of `draft-ietf-httpapi-ratelimit-headers-11` |
| `Retry-After` | Response | 429, 503, and 409 `IDEMPOTENCY_REQUEST_IN_PROGRESS` |
| `Idempotent-Replayed: true` | Response | Replayed stored response |
| `Cache-Control` | Response | `no-store` by default; `private, no-cache` with `ETag`; `public, max-age=300` for configuration and catalogue |

## 9. HTTP cache

- `getAppConfig`, `listSubjects`, `listTopics`: `ETag` and `Cache-Control: public, max-age=300`; `If-None-Match` gives 304.
- Personal resources read often (`getMe`, `getHunt`, `getMyReport`, `getMisconception`, admin reads): `ETag` and `private, no-cache`.
- Everything else, turns and debriefs included: `no-store`.

## 10. Rate limits and quotas

| Scope | Limit |
| --- | --- |
| Sign-in code, per address | 3 per 15 minutes, 10 per day, growing delay between resends (60 s, 120 s, 300 s) |
| Sign-in code, per IP address | 20 per hour, after Turnstile |
| Code verification | 5 attempts per code |
| Hunts started | S-05 per learner per UTC day (`DAILY_HUNT_QUOTA_REACHED`) |
| Unresolved hunts | S-09 per learner (`ACTIVE_HUNT_LIMIT_REACHED`) |
| Teaching turns | S-07 per learner per UTC day (`DAILY_TURN_QUOTA_REACHED`), plus 10 per minute |
| Any authenticated operation | 120 per minute per account |

S-xx values are settings changed by an administrator; the others live in server configuration. Changing them never changes the contract.

## 11. Languages

- The server returns **codes**, never screen text, with four exceptions that are authored or generated content: subject and topic names (`LocalizedText`), the student's replies, hint text, and the revealed misconception.
- Applications translate error codes, states, reactions, feedback codes and event types into Arabic, French and English. A missing translation key fails the application's CI.
- Arabic screens are right to left; digits are Western digits in all three languages.

## 12. Operation names

`operationId` in camelCase, verb first: `createHunt`, `listTurns`, `abandonHunt`. It names the generated client methods and server interfaces and never changes once published.
