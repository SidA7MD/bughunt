# Authentication and sessions

One mechanism for every client (web, Android, iOS): a one-time code by e-mail, then a short access token and a rotating refresh token. The administration host adds Cloudflare Access on top.

## 1. Sign-in by e-mail code

```mermaid
sequenceDiagram
  participant App as Application
  participant API as API
  participant Mail as E-mail provider
  App->>API: POST /v1/auth/otp-requests (email, X-Turnstile-Token)
  API->>API: Turnstile, limits, address checks
  API->>Mail: Code (through the outbox)
  API-->>App: 202 otpRequestId, expiresAt, resendAvailableAt
  App->>API: POST /v1/auth/otp-verifications (otpRequestId, code, device)
  API->>API: HMAC compare, 5 attempts, single use
  API-->>App: 200 accessToken, refreshToken, account
```

Server rules:

- 6-digit code from a cryptographic generator, valid 10 minutes, stored as an **HMAC** with a key outside the database: a plain hash of 6 digits is found by brute force.
- 5 attempts per code; then `OTP_ATTEMPTS_EXCEEDED` and a new code is needed.
- The same response whether or not the address has an account: no account enumeration.
- Turnstile is verified by the server before anything is sent.
- First successful sign-in creates the account with the single role `LEARNER`.
- **Jury demo account** (BR-18): a reserved address with a fixed code works only while the `judgeDemo` feature flag is on. It is switched off after judging.

## 2. Tokens

| Token | Format | Lifetime | Storage in the application |
| --- | --- | --- | --- |
| Access | JWT signed ES256 | 15 minutes | Memory |
| Refresh | Opaque 256-bit string, hashed in the database | 90 days, sliding | Web: `sessionStorage` (gone when the tab closes), under a strict Content-Security-Policy. Mobile: Keychain or Keystore |

Keeping the web refresh token in `sessionStorage` is an accepted risk for v1, recorded in `07-security.md` section 4: an XSS could read it. The strict CSP (no inline script, no third-party script) is the mitigation; an `HttpOnly` cookie is the planned replacement.

JWT claims, deliberately minimal: `iss`, `aud`, `sub` (account id), `sid` (session), `jti`, `iat`, `nbf`, `exp`. **No role and no status in the token**: the server reads them at every request (cached a few seconds), so a suspension or a role change applies at once.

Validation follows RFC 8725: algorithm enforced (ES256 only, never `none`), `iss`, `aud`, `exp`, `nbf` checked, session active in the database. Signing keys rotate; the previous public key stays accepted for one access-token lifetime.

## 3. Refresh and theft detection

```mermaid
sequenceDiagram
  participant App as Application
  participant API as API
  App->>API: Request with expired token
  API-->>App: 401 TOKEN_EXPIRED
  App->>API: POST /v1/auth/token-refreshes (R1)
  API->>API: R1 valid and unused: mark used
  API-->>App: 200 new pair (R2)
  App->>API: Replays the first request
  Note over App,API: If R1 is presented again
  API->>API: Reuse: revoke the whole session
  API-->>App: 401 REFRESH_TOKEN_REUSED
```

Client rules:

- One refresh at a time: requests failing with `TOKEN_EXPIRED` wait for the same refresh (lock in the HTTP interceptor).
- After a successful refresh, replay the first request once, with the **same** `Idempotency-Key`.
- `REFRESH_TOKEN_INVALID`, `REFRESH_TOKEN_REUSED`, `TOKEN_INVALID`: clear tokens and go to sign-in. Never loop.
- Lost response during refresh: if R1 is presented again within 30 seconds of its rotation **and R2 has never been used**, the server returns **the same pair**. R2 is kept encrypted for those 30 seconds only. Theft detection is intact: there is still only one R2.

## 4. Roles

| Role | How it is obtained | Operations |
| --- | --- | --- |
| `LEARNER` | Every account, at creation | Hunts, report, class memberships |
| `INSTRUCTOR` | Granted by an administrator (`updateAdminAccount`) after checking the person teaches | Misconception authoring, trial hunts, classes |
| `ADMIN` | Granted by another administrator | `/v1/admin/*`, on the administration host only |
| Suspended status | Set by an administrator | Nothing but sign-out: `403 ACCOUNT_SUSPENDED`, sessions revoked, streams closed |

`x-roles` on each operation is the source of truth. `ANY` means any signed-in account; `PUBLIC` means no token.

## 5. Sessions

- One session per installation (`installationId`); at most 5 active sessions per account, the oldest revoked beyond.
- `logout` revokes the current session, its refresh token and its event streams.

## 6. Account deletion (BR-16)

1. `requestAccountDeletionOtp` sends a code to the account's address.
2. `deleteMyAccount` checks the code, revokes every session and deletes the profile, hunts, turns, diagnoses, flags and memberships. Authored misconceptions that are published stay in the bank without the author link.
3. Class aggregates already computed keep their counts, without any link to the person.

## 7. Administration host

```mermaid
flowchart LR
  B["Browser"] --> A["Cloudflare Access: identity and MFA"]
  A --> C["admin host"]
  C --> S["Server"]
  S --> V1["Verifies Cf-Access-Jwt-Assertion (signature, audience, issuer)"]
  V1 --> V2["Verifies bearer token and ADMIN role"]
```

- Both are required on `/v1/admin/*` (security `bearerAuth` **and** `cloudflareAccess` in the contract). Being behind Cloudflare is never enough: the server verifies the Access token itself.
- The Access identity (e-mail) is written in every audit entry.
- An administrator cannot change their own roles or status (`SELF_ROLE_CHANGE_FORBIDDEN`): it takes two people to create or remove an administrator.
