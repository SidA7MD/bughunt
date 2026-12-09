# Module Administration

Review queue, AI reply quality, accounts, settings and audit. Served only on the administration host, behind Cloudflare Access verified by the server, with the ADMIN role (`02-authentication-and-sessions.md` section 7).

## 1. Operations

| operationId | Effect | Audited |
| --- | --- | --- |
| `listReviewQueue`, `decideMisconceptionReview` | Misconception review (`modules/misconceptions.md`) | Decision: yes |
| `listTurnFlags` | Reported AI replies with their context, for prompt review | No (read) |
| `listAdminAccounts`, `getAdminAccount` | Find accounts | No (read) |
| `updateAdminAccount` | Grant or remove INSTRUCTOR and ADMIN, suspend or reactivate | Yes |
| `getSettings`, `updateSettings` | S-01 to S-09 | Change: yes |
| `listAuditEvents` | Audit log | No (read) |

## 2. Settings

| Key | Field | Default | Bounds | Effect |
| --- | --- | --- | --- | --- |
| S-01 | `turnLimit` | 20 | 5 to 100 | Turns per hunt |
| S-02 | `diagnosisAttemptLimit` | 3 | 1 to 10 | Diagnosis attempts per hunt |
| S-03 | `hintLimit` | 3 | 0 to 3 | Hints per hunt |
| S-04 | `inactivityExpiryMinutes` | 60 | 10 to 10080 | Inactivity before EXPIRED |
| S-05 | `dailyHuntQuota` | 10 | 1 to 100 | Hunts started per learner per UTC day |
| S-06 | `hintPenaltyPoints` | 10 | 0 to 100 | Points per hint |
| S-07 | `dailyTurnQuota` | 200 | 10 to 2000 | Turns per learner per UTC day |
| S-08 | `classMemberLimit` | 200 | 1 to 10000 | Members per class (new classes) |
| S-09 | `maxActiveHunts` | 3 | 1 to 10 | Unresolved hunts per learner |

Values live in the `settings` table, never as constants in code. New values apply to hunts and classes created afterwards. `SETTING_VALUE_INVALID` lists out-of-bounds fields in `errors`.

## 3. Rules

- **Every write produces its audit entry in the same transaction**, with the actor, the Access identity, the changes, the reason and the trace id. No reason, no change (`reason` is required by the schema).
- **Two-person rule**: an administrator cannot change their own roles or status (`SELF_ROLE_CHANGE_FORBIDDEN`).
- **Suspension** revokes sessions and closes streams at once; roles and status are read at every request, never from the token.
- **Audit chain**: each entry stores the SHA-256 of the previous one; a nightly job verifies the chain and alerts on a break.
- **Conversations**: an administrator sees a conversation only through a flagged turn, never by browsing hunts.

## 4. Required tests

- Each write: audit entry present, same transaction (a forced failure after the change leaves neither).
- 20 parallel audit inserts: chain intact.
- Self change refused; change by another administrator accepted.
- Learner or instructor token on `/v1/admin/*`: 403; any call without a valid Access token: 401; any `/v1/admin/*` call on the api host: 404.
- Settings change during running hunts: running hunts unchanged.
