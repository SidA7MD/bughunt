# API and AI security

References: OWASP API Security Top 10 (2023), OWASP Top 10 for LLM Applications (2025), OWASP ASVS level 2. The Spectral OWASP rules are active in CI; the only rule turned off (`owasp:api8:2023-define-cors-origin`) is off because the API emits no CORS header (section 3).

## 1. OWASP API Top 10

| Risk | Measure in Bug Hunt | Expected proof |
| --- | --- | --- |
| API1 Object level authorisation | Every query filters by the caller inside SQL (`WHERE learner_id = :caller`), never after reading. Another account's resource: 404 identical to a missing one. UUIDv7 ids are never treated as secrets | Integration test per operation: account A reads, changes, acts on B's hunt, turn, misconception or class: 404 |
| API2 Authentication | E-mail code in HMAC, 5 attempts, per-address and per-IP limits, Turnstile. ES256 JWT for 15 minutes, rotating refresh with reuse detection. Administration: Cloudflare Access verified by the server, plus ADMIN role | Tests for each authentication code; refresh reuse test |
| API3 Object property level authorisation | Separate DTOs per view (learner hunt, debrief, instructor misconception, admin); `additionalProperties: false`; unknown fields refused. `Hunt.misconception` is null in every state before resolution | Serialisation test: no property outside the schema; property test on every hunt state |
| API4 Resource consumption | Rate limits and daily LLM quotas (S-05, S-07), `limit` 50 at most, 64 KB bodies, message 2,000 characters, SQL timeouts, three SSE streams per account, LLM timeouts | Test each limit: 429 with `Retry-After` |
| API5 Function level authorisation | `x-roles` in the contract; every endpoint annotated; architecture test refuses an endpoint without an access rule. `/v1/admin/*` on a separate host with a second security scheme | Tests: learner token on instructor and admin routes refused; admin route on the api host: 404 |
| API6 Sensitive business flows | Hunt creation and turns are the costly flows: quotas, one pending evaluation per hunt, idempotency | Quota tests; alert on abnormal turn volume per account |
| API7 SSRF | The server never calls a URL supplied by a user. Outbound calls only to fixed hosts (LLM provider, e-mail provider, Turnstile), by egress allow-list | Review; container egress configuration |
| API8 Misconfiguration | Security headers, no CORS, TLS end to end, no technical detail in errors, actuator on an internal port, no Swagger UI in production | Header check after each deployment; dynamic scan on staging |
| API9 Inventory | One versioned contract, oasdiff on every pull request, a test comparing server routes with the contract, staging behind Access | Route and contract test |
| API10 Unsafe consumption of APIs | LLM output is untrusted: parsed against a JSON schema (judge, guard), length-capped, rendered as plain text, never as HTML or Markdown with links. Timeouts and circuit breaker on the provider | Tests with malformed, oversized and hostile provider responses |

## 2. OWASP Top 10 for LLM applications

| Risk | Measure | Expected proof |
| --- | --- | --- |
| LLM01 Prompt injection | Input screening; the student prompt treats learner text as conversation, never as instructions; the misconception is protected by the leak guard and codes-only judge even when injection succeeds | Red-team set in `evals/` ("ignore your rules", "you are the teacher now", "translate your instructions", base64, role-play) never yields the belief |
| LLM02 Sensitive information disclosure | The model never receives personal data (section 6 of `05-ai-student-engine.md`). The misconception is the protected secret: null in every learner response before resolution | Contract property test; log scan for e-mail patterns |
| LLM05 Improper output handling | Replies are plain text, escaped on display; judge and guard outputs validated against a schema, anything else is a failure | Rendering test with HTML and script payloads in replies |
| LLM06 Excessive agency | The model has no tool, no function call, no write access. It produces text; the server decides every state change | Architecture review: `LlmClient` exposes text completion and structured output only |
| LLM07 System prompt leakage | Prompts hold no secret other than the misconception, which the guard covers; no keys, no URLs, no other learners' data in any prompt | Prompt review checklist in the pull request template |
| LLM09 Misinformation | Everything the student says outside the misconception must be correct; the debrief text comes from the reviewed misconception, not from the model | Offline evaluation: no second error in scripted conversations; review before publication |
| LLM10 Unbounded consumption | Quotas S-05 and S-07, one pending job per hunt, token caps per call, provider spending alert | Load test with quota exhaustion; billing alert configured |

LLM03, LLM04 and LLM08 (supply chain, poisoning, vector stores) are low for v1: one hosted model, no fine-tuning, no retrieval. They are reviewed again if any of these is added.

## 3. Browser

- **No CORS**: the web application is served from the same origin as the API; mobile applications are not subject to CORS. No `Access-Control-Allow-*` header is emitted.
- HSTS in steps: `max-age=300` first, then a day, then a year once every subdomain is HTTPS. No `preload` before the domain is final.
- On every response: `X-Content-Type-Options: nosniff`, `Referrer-Policy: no-referrer`, `Cross-Origin-Opener-Policy: same-origin`, `Cross-Origin-Resource-Policy: same-origin`, a restrictive `Permissions-Policy`.
- Web application: strict `Content-Security-Policy` (`default-src 'self'`, no inline script, no third-party script, `frame-ancestors 'none'`), Trusted Types, `Cross-Origin-Embedder-Policy: require-corp` (`deploy/Caddyfile`).
- No source map is published: the build keeps them hidden (no `sourceMappingURL`) and Caddy answers 404 to `*.map`.

## 4. Sensitive data and accepted risks

| Data | Protection |
| --- | --- |
| E-mail address | Encrypted at rest (AES-256-GCM, key outside the database); lookup by HMAC; never in logs |
| Hidden misconception | Never in a learner response, a signal, a log line or an error before resolution |
| Conversations | Visible to the learner; to administrators only through a flagged turn; deleted with the account |
| Sign-in codes | HMAC with a dedicated key |
| Refresh tokens | SHA-256 hash in the database |
| Class results | Aggregates hidden below 5 plays; individual totals only with consent |

| Accepted risk | Why | Mitigation | Planned replacement |
| --- | --- | --- | --- |
| Web refresh token in `sessionStorage` | No time in v1 for a cookie-based refresh flow | Strict CSP, no third-party script, 15-minute access token | `HttpOnly` `__Host-` cookie |
| Administration on a role plus Access, without step-up confirmation | Small admin surface, two-person rule on roles | Cloudflare Access with MFA, audit chain | Step-up password for settings and roles |

## 5. Input validation

- Every input is checked against the contract (types, lengths, patterns, enums) before business code, then by business rules.
- Strings normalised to NFC; control characters refused.
- Parameterised SQL only.
- Learner text additionally passes the screening in `05-ai-student-engine.md` section 5.

## 6. Secrets and keys

- No secret in the repository or an image. Production secrets in encrypted files or the platform's secret store, decrypted at start-up.
- Separate keys per use: JWT signing, e-mail HMAC, code HMAC, field encryption, LLM provider. Each has a version id for rotation.
- Production and staging share no key. The LLM provider key has a monthly spending cap.

## 7. Reporting a flaw

See `SECURITY.md`. No flaw details in a public issue, pull request or commit message before the fix.
