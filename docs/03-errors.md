# Errors

## 1. Format

Every error is an RFC 9457 `Problem`, content type `application/problem+json`.

```json
{
  "type": "https://api.bughunt.app/problems/hunt-version-mismatch",
  "title": "Hunt changed since it was displayed",
  "status": 409,
  "code": "HUNT_VERSION_MISMATCH",
  "instance": "/v1/hunts/0194b1c2-3d41-7f61-9c04-d4e5f6071801/turns",
  "traceId": "4bf92f3577b34da6a3ce929d0e0e4736"
}
```

| Field | Use |
| --- | --- |
| `code` | **The only field the client interprets.** Stable, never renamed, translated by the application |
| `status` | Copy of the HTTP status |
| `type` | Stable URI derived from the code (`https://api.{domain}/problems/{code-in-kebab-case}`). The server serves a page generated from `errors.yaml` there; the client never dereferences it |
| `title`, `detail` | For developers and logs, in English. Never displayed, never personal data, **never misconception content** |
| `traceId` | OpenTelemetry trace id; shown small on the generic error screen |
| `errors` | Field errors for `VALIDATION_FAILED`, `MISCONCEPTION_INCOMPLETE` and `SETTING_VALUE_INVALID` |
| `remainingAttempts`, `retryAfterSeconds` | Extensions useful to the screen, depending on the code |

Validation error:

```json
{
  "type": "https://api.bughunt.app/problems/validation-failed",
  "title": "Request validation failed",
  "status": 400,
  "code": "VALIDATION_FAILED",
  "traceId": "0af7651916cd43dd8448eb211c80319c",
  "errors": [
    {"field": "message", "code": "TOO_LONG"},
    {"field": "hintLevel", "code": "NOT_ALLOWED"}
  ]
}
```

Field codes: `REQUIRED`, `TOO_SHORT`, `TOO_LONG`, `PATTERN`, `OUT_OF_RANGE`, `NOT_ALLOWED`, `INVALID_FORMAT`.

## 2. Catalogue

- Source of truth: `api/errors.yaml` (code, status, meaning, client action, rules).
- Each operation lists its possible codes in `x-error-codes`, and each error status of the operation names its codes.
- CI checks both agree (`tools/verify_contract.py`). Readable view: `references/error-catalogue.md`.

Adding a code: add it to `errors.yaml`, cite it in the operations, add its translation in the three languages. An existing code never changes meaning or status.

## 3. Client handling

Order in the network interceptor:

| Situation | Behaviour |
| --- | --- |
| `426 APP_VERSION_UNSUPPORTED` | Blocking update screen (web: reload) |
| `401 TOKEN_EXPIRED` | Refresh once, replay once with the same idempotency key |
| Other 401 | Clear tokens, back to sign-in |
| `403 ACCOUNT_SUSPENDED` | Suspension screen with the support contact |
| 400, 422 | Show the error next to the field; do not retry |
| 404 | Remove the item, refresh the list; neutral message |
| 409, 412 | **Reload the resource**, show the real state, let the user decide. Never an automatic retry |
| `409 HUNT_BUSY` | Keep the "student is thinking" state; wait for the signal, then reload the hunt |
| `409 IDEMPOTENCY_REQUEST_IN_PROGRESS` | Wait `Retry-After`, replay with the **same** key, 3 times at most. Do not reload |
| 429 | Wait `Retry-After`; for a daily quota, show the reset time instead of retrying |
| 500 | One retry after random backoff for a read or a keyed call; otherwise generic message with `traceId` |
| 503 | Wait `Retry-After`, 2 retries at most, then a degraded message ("the student is unavailable") |
| Network cut, timeout | Retries with exponential backoff and jitter (section 4), same key |
| Unknown code | Generic message for its status class; log the code |

## 4. Retries

One policy: **exponential backoff with full jitter**. Attempt n waits a random time between 0 and `min(8 s, 0.5 s × 2^n)`, or `Retry-After` when the server sends it. Never an immediate retry.

| Request | Automatic retry |
| --- | --- |
| GET, PUT, DELETE | Cut or timeout: up to 3. 500: one. 503: 2 at most, after `Retry-After` |
| POST and PATCH with `Idempotency-Key` | Same limits, always the **same** key, and only while the action's screen is open |
| POST without `Idempotency-Key` | Never |
| Other 4xx | Never |

A teaching turn, a diagnosis or an abandonment is **never queued for later**: replayed minutes afterwards it would act on a hunt the learner no longer sees (ADR 0006).

## 5. Server side

- One exception handler turns typed business exceptions into `Problem`. No controller builds an error response itself.
- An unexpected exception becomes `500 INTERNAL_ERROR`; details go to logs and error tracking, never to the response.
- A resource of another account answers `404 NOT_FOUND` exactly like a missing one (same body, similar timing).
- A database constraint violation that reaches the handler is translated into its business code (for example `ALREADY_CLASS_MEMBER`), never a 500.
- Error logs hold `traceId`, `code`, `operationId`, account id; never e-mail addresses, message text or misconception content.
