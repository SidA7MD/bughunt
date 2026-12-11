# ADR 0013 · Sign-in by e-mail address, without a code

- Status: accepted
- Date: 2026-12-09

## Context

Bug Hunt will not be published as a product: it is played by a jury and by known classes. Sign-in by e-mail code (`docs/02-authentication-and-sessions.md` section 1) needs an e-mail provider, Turnstile, code limits and a deliverability setup, for a protection this use does not need. The e-mail provider was still an open point before phase 2.

## Options considered

| Option | Benefit | Cost |
| --- | --- | --- |
| E-mail code (current design) | Proves the person owns the address | E-mail provider, Turnstile, resend limits, codes to store and expire |
| E-mail address only, no check | No provider, one screen, an account found again from any device | Anyone who knows an address can open that account |
| E-mail and password | Real protection without e-mail | Sign-up and password screens, no reset without e-mail |
| Display name only | Simplest | The account is lost with the browser storage |

## Decision

Sign-in takes an e-mail address and a device, and opens a session at once: `signIn` (`POST /v1/auth/sign-ins`). The first sign-in with an address creates the account with the role `LEARNER`. Account deletion needs no code.

`createOtpRequest`, `verifyOtp` and `requestAccountDeletionOtp` stay in the contract, marked deprecated and never implemented: removing them is a breaking change inside `/v1`. The code fields of `deleteMyAccount` become optional and are ignored.

Everything after sign-in is unchanged: ES256 access token, rotating refresh token with reuse detection and grace window, sessions, roles read at every request, logout, suspension.

## Consequences

- No e-mail is ever sent; no e-mail provider and no Turnstile key are needed.
- The address is still personal data: stored encrypted, looked up by HMAC, never logged.
- BR-18 (jury demo account during judging only) loses its restriction: the jury signs in with any address. The `judgeDemo` flag has nothing to switch.
- Rate limits per client address stay the only brake on scripted sign-ins.
- Before any public release, sign-in must prove ownership of the address again (a new ADR).

## Measures

- Sign-ins per address and per client address, to see abuse if a class link leaks.
