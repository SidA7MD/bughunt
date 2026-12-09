# Realtime

One principle: **the server sends a signal, the client reloads the resource through REST**. A signal never carries message text, a reply, a score, a verdict or misconception content. Every action goes through REST; realtime only flows from server to client (ADR 0004).

## 1. Two channels, one source

```mermaid
flowchart LR
  T["Business transaction"] --> F["Row in user_feed (same transaction)"]
  F --> N["NOTIFY on commit"]
  N --> S["Open SSE stream: sent at once"]
  F --> Y["GET /v1/sync: catch-up"]
```

| Channel | When | Guarantee |
| --- | --- | --- |
| SSE `GET /v1/events` | Application open | Immediate delivery, exact resume with `Last-Event-ID` |
| `GET /v1/sync` | Back to foreground, stream unavailable | Full catch-up from a sequence, 30 days of retention |

Push notifications are out of scope for v1: a hunt is played with the application open. Adding them later is additive (same feed, an outbox row per push).

## 2. Signal format

```json
{
  "sequence": 1842,
  "type": "turn.completed",
  "resourceType": "TURN",
  "resourceId": "0194b1c2-4e51-7a72-8d05-e5f607182901",
  "parentId": "0194b1c2-3d41-7f61-9c04-d4e5f6071801",
  "resourceVersion": 10,
  "occurredAt": "2026-12-09T13:41:15Z"
}
```

- `sequence`: per account, strictly increasing in commit order. Used as the SSE `id`.
- `parentId`: the hunt of a turn or diagnosis, so the client knows which screen to refresh.
- `resourceVersion`: for hunt-level signals, the hunt version after the change; if the displayed version is equal or higher, the client does not reload.

SSE frame:

```text
id: 1842
event: turn.completed
data: {"sequence":1842,"type":"turn.completed","resourceType":"TURN","resourceId":"0194b1c2-4e51-7a72-8d05-e5f607182901","parentId":"0194b1c2-3d41-7f61-9c04-d4e5f6071801","resourceVersion":10,"occurredAt":"2026-12-09T13:41:15Z"}

: keepalive
```

## 3. Event catalogue

| Type | Recipient | Trigger | Reload |
| --- | --- | --- | --- |
| `turn.completed` | Learner | Worker wrote the reply | `getTurn`, `getHunt` |
| `turn.failed` | Learner | Generation failed or reply blocked | `getTurn`, `getHunt` |
| `diagnosis.evaluated` | Learner | Judge verdict written | `getDiagnosis`, `getHunt` |
| `hunt.resolved` | Learner | SOLVED or REVEALED (budget, attempts, abandonment) | `getHunt`, then `getHuntDebrief` |
| `hunt.expired` | Learner | Scheduled task after S-04 of inactivity | `getHunt` |
| `report.updated` | Learner | A PRACTICE or CLASS hunt resolved | `getMyReport` |
| `misconception.review_decided` | Instructor | `decideMisconceptionReview` | `getMisconception` |
| `class.member_joined` | Instructor | `joinClass` | `getClass` |
| `admin.review_submitted` | Administrators | `submitMisconception` | `listReviewQueue` |
| `admin.turn_flagged` | Administrators | `flagTurn` | `listTurnFlags` |

Adding a type is additive: applications ignore an unknown type and call `syncEvents` as usual.

## 4. Server

- **Write**: the `user_feed` row is inserted in the business transaction, the sequence comes from a per-account counter locked in that transaction, and `pg_notify('user_feed', accountId)` is called inside it: PostgreSQL delivers it only on commit, never for a rolled-back transaction.
- **Fan-out**: each instance listens on a dedicated connection and, on notification, reads the rows past the last sequence sent to each open stream of that account. Several instances work without a broker.
- **Resume**: with `Last-Event-ID`, missed rows are sent before live ones, without gap or duplicate.
- **Keep-alive**: `: keepalive` every 20 seconds (Cloudflare closes idle connections after 100 seconds). Headers: `Content-Type: text/event-stream`, `Cache-Control: no-store`, `X-Accel-Buffering: no`.
- **Authentication**: checked when the stream opens. The server closes it when the access token expires; the client refreshes and reopens with `Last-Event-ID`. A suspended account's streams close at once.
- **Limits**: three streams per account; a fourth closes the oldest.
- **Retention**: 30 days, then batch purge. `sync` with an older sequence returns `resyncRequired: true`.

## 5. Application

- The stream opens when the application is in the foreground and closes in the background.
- Reconnection: 1 s, 2 s, 5 s, 10 s, then 30 s, with 20 % jitter. After three failures, poll `syncEvents` every 5 seconds while a turn or diagnosis is pending, every 30 seconds otherwise.
- **Pending fallback**: while a turn is `PENDING` and no signal arrived, read `getTurn` every second, 30 times at most, then show an error and offer to send again.
- The last processed sequence is kept; an event already processed is ignored.
- Reloads are grouped: several signals on the same hunt within a second give one `getHunt`.
- On return to the foreground: `syncEvents?since=<last sequence>` until `hasMore: false`.
- `resyncRequired: true`: clear caches and reload open screens.
