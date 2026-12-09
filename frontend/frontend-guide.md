# Bug Hunt · Frontend guide

Reference for the Bug Hunt web application: design language, screens, the hunt screen in detail, data and realtime handling, languages, accessibility, performance and tests. It follows the API contract (`api/openapi.yaml`) and the system design (`architecture/system-design.md`); when they disagree, they win.

Design principle in one line: **paper and ink, one red bug, one thing to do at a time.**

## 1. Purpose and scope

One React application, installable as a progressive web app, for three kinds of people:

| Audience | Host | Main job |
| --- | --- | --- |
| Learners | `app` (same origin as `api.{domain}`) | Play hunts, read debriefs and the gap report, join classes |
| Instructors | `app` | Write misconceptions, play trials, run classes |
| Administrators | `admin.{domain}`, behind Cloudflare Access | Review misconceptions, read flagged replies, manage roles, settings, audit |

The administration screens are a separate build entry served only on the admin host, so no admin code ships to learners.

## 2. Design language

### 2.1 The idea

Bug Hunt looks like a **teacher's notebook with one specimen pinned in it**. Everything is ink on paper: thin rules, calm type, generous space. The only colour is a red bug: the hidden misconception. It appears when the learner is getting close to it, when they find it, and in the report where it was missed. Because red means only that, the learner learns to read the screen in one glance.

### 2.2 Rules

| Rule | Application |
| --- | --- |
| One accent | Red (`--bug`) only for the bug: the bug mark, a MATCH, the AHA, blind spots in the report. Never for buttons, links, errors or decoration |
| Errors | Ink, bold, with an icon and the fix in words; never red alone |
| One primary action per screen | Filled ink button; everything else outline or plain text |
| No coloured selection | Active tabs and selected items use weight and a filled background, never a coloured line or bar |
| Borders, not shadows | 1 px rules; no drop shadows, no gradients |
| Real states | Every screen has empty, loading, error and offline states; the hunt screen adds thinking |
| Calm motion | One meaningful motion (the AHA); everything else is instant or a 150 ms fade |

### 2.3 Tokens

| Token | Light | Dark | Use |
| --- | --- | --- | --- |
| `--paper` | `#ffffff` | `#0e0f11` | Background |
| `--ink` | `#121316` | `#eceae6` | Text, primary buttons, rules that matter |
| `--mute` | `#5d6168` | `#a3a6ad` | Secondary text, meta |
| `--rule` | `#e3e4e7` | `#2a2c31` | Dividers, input borders |
| `--wash` | `#f5f5f6` | `#17181b` | Student bubbles, code, hover |
| `--bug` | `#d6331f` | `#ff6a52` | The bug, and nothing else |

Contrast: ink on paper and mute on paper pass WCAG AA in both themes; red is never the only carrier of meaning (it always comes with the bug mark or a word).

### 2.4 Type

| Role | Latin | Arabic | Size |
| --- | --- | --- | --- |
| Titles | Space Grotesk 600 | IBM Plex Sans Arabic 600 | 28 to 40 px |
| Section titles | Space Grotesk 600 | IBM Plex Sans Arabic 600 | 20 px |
| Body and chat | Inter 400 | IBM Plex Sans Arabic 400 | 16 px (chat 17 px) |
| Meta | Inter 500 | IBM Plex Sans Arabic 500 | 13 px |
| Code in messages | JetBrains Mono | same | 14 px |

- Four sizes only. Line height 1.6 for Latin text, 1.8 for Arabic. No letter spacing in Arabic.
- Arabic fonts load only when the interface or the hunt language is Arabic.
- Digits are Western (0123) in all three languages: `Intl.NumberFormat(locale + '-u-nu-latn')`.

### 2.5 Space and shape

4 px grid; spacing steps 4, 8, 12, 16, 24, 32, 48, 64. Radius 8 px on controls and bubbles, 12 px on sheets. Content width 720 px for reading screens, 1120 px for tables. Touch targets at least 44 × 44 px.

### 2.6 The bug mark

A small drawn beetle, 16 to 28 px, always red, always with a text label for screen readers. Three forms:

| Form | Where | Meaning |
| --- | --- | --- |
| Hidden (outline, grey, with a question mark) | Hunt header in ACTIVE | There is a bug in this student; you have not found it |
| Pinned (filled red, with a pin line) | Hunt header in CORRECTING, debrief, report | Found |
| Released (lifts off the pin and fades) | AHA moment | Fixed |

## 3. Stack and structure

| Need | Choice |
| --- | --- |
| Base | React, Vite, TypeScript strict |
| Routing | TanStack Router, typed routes, state in the URL for filters |
| Server state | TanStack Query |
| API client | Generated from `openapi.yaml` with orval; never edited by hand |
| Styling | Tailwind CSS with the tokens above as CSS variables; logical properties only (`ms-`, `me-`, `ps-`, `pe-`, `start`, `end`) |
| Forms | react-hook-form and Zod schemas generated from the contract |
| Languages | i18next with ICU messages |
| Realtime | A small SSE client of our own (about 80 lines), not a library |
| Errors and traces | Sentry, with message text and e-mail scrubbed |
| Install | Web app manifest and a service worker that caches the app shell only, never API responses |

```text
web/
├── src/
│   ├── app/            entry for app.{domain}: routes, providers
│   ├── admin/          entry for admin.{domain}: routes, providers
│   ├── api/            generated client (do not edit), interceptor, query keys
│   ├── realtime/       SSE client, sync, event-to-invalidation map
│   ├── features/
│   │   ├── auth/       sign-in, code, session
│   │   ├── hunt/       hunt screen, composer, diagnosis sheet, debrief
│   │   ├── catalog/    subject, topic, difficulty pickers
│   │   ├── report/     gap report
│   │   ├── classes/    learner and instructor class screens
│   │   ├── authoring/  misconception editor, trial
│   │   └── admin/      reviews, flags, accounts, settings, audit
│   ├── ui/             design system components
│   ├── i18n/           ar.json, fr.json, en.json, ICU helpers
│   └── lib/            idempotency keys, formatting, clock
└── e2e/                Playwright scenarios
```

Feature folders never import from each other; shared pieces move to `ui/` or `lib/`. ESLint boundaries enforce it.

## 4. Screens and routes

### 4.1 Learner

| Route | Screen | Operations |
| --- | --- | --- |
| `/sign-in` | E-mail and Turnstile | `createOtpRequest` |
| `/sign-in/code` | Six-digit code, resend countdown | `verifyOtp` |
| `/` | Home: hunts in progress, start a hunt, last report summary | `listMyHunts?scope=ACTIVE`, `getMe` |
| `/hunts/new` | Subject, topic, difficulty, language, code-switching | `listSubjects`, `listTopics`, `createHunt` |
| `/hunts/:huntId` | The hunt screen (section 5) | `getHunt`, `listTurns`, `createTurn`, `getTurn`, `createDiagnosis`, `getDiagnosis`, `createHint`, `abandonHunt`, `flagTurn` |
| `/hunts/:huntId/debrief` | Revealed misconception, symptom turns, score | `getHuntDebrief` |
| `/hunts` | History | `listMyHunts` |
| `/report` | Gap report | `getMyReport` |
| `/classes` | My classes, join by code | `listMyClassMemberships`, `joinClass`, `leaveClass` |
| `/settings` | Name, language, sign out, delete account | `getMe`, `updateMe`, `logout`, `requestAccountDeletionOtp`, `deleteMyAccount` |

### 4.2 Instructor

| Route | Screen | Operations |
| --- | --- | --- |
| `/teach` | My misconceptions by status | `listMyMisconceptions` |
| `/teach/misconceptions/new` | Editor (section 7) | `createMisconception` |
| `/teach/misconceptions/:id` | Editor, submit, archive, play trial | `getMisconception`, `updateMisconception`, `submitMisconception`, `archiveMisconception`, `createTrialHunt` |
| `/teach/classes` | Classes and join codes | `listMyClasses`, `createClass` |
| `/teach/classes/:classId` | Class report | `getClass`, `getClassReport` |

### 4.3 Administrator (admin host)

| Route | Screen | Operations |
| --- | --- | --- |
| `/reviews` | Queue, oldest first | `listReviewQueue` |
| `/reviews/:id` | Misconception, decision with reason | `getMisconception`, `decideMisconceptionReview` |
| `/flags` | Flagged replies with context | `listTurnFlags` |
| `/accounts` | Search by e-mail, roles, suspension | `listAdminAccounts`, `getAdminAccount`, `updateAdminAccount` |
| `/settings` | S-01 to S-09 with bounds and reason | `getSettings`, `updateSettings` |
| `/audit` | Audit log | `listAuditEvents` |

### 4.4 Navigation

- Learner: a top bar with three items (Play, Report, Classes) and the account menu; on phones a bottom bar with the same three.
- The hunt screen hides navigation: one task, full height, a single back arrow.
- Instructor items appear in the same bar only for accounts with the INSTRUCTOR role.

## 5. The hunt screen

### 5.1 Anatomy

| Zone | Content |
| --- | --- |
| Header | Back, topic name, student name and avatar, the bug mark (hidden or pinned), turns left, attempts left |
| Conversation | Learner bubbles at the end side, student bubbles at the start side; the reaction under each student reply |
| Status line | One sentence that tells the learner what to do now (section 5.3) |
| Composer | Text area, send button; Enter sends, Shift+Enter adds a line |
| Action row | "Name the bug" (primary when ACTIVE), Hint, Give up; shown only if in `allowedActions` |

The buttons come **only** from `hunt.allowedActions`. The application never decides on its own whether an action is allowed.

### 5.2 Message rendering

- Plain text, escaped. Fenced code (```` ``` ````) is shown as a code block; inline backticks as code. No links, no HTML, no images, no Markdown beyond code.
- Direction per message: `dir="auto"`, so an Arabic sentence inside a French hunt reads correctly.
- Reaction under the student bubble: a small text tag (Confident, Insists, Confused). NEUTRAL shows nothing. AHA is the moment in section 5.5.
- Long conversations: the list keeps the last 30 turns rendered and loads older ones on scroll up (`listTurns` cursor).

### 5.3 States

| Server state | Client sub-state | Status line | Composer | Bug mark |
| --- | --- | --- | --- | --- |
| ACTIVE | idle | Teach, ask, and watch what it gets wrong. | Enabled | Hidden |
| ACTIVE | thinking (turn PENDING) | The student is thinking… | Disabled, text kept | Hidden |
| ACTIVE | judging (diagnosis PENDING) | Checking your diagnosis… | Disabled | Hidden, pulsing once |
| CORRECTING | idle | You found it. Now fix it: explain why it is wrong. | Enabled | Pinned |
| SOLVED | | It understood. | Hidden | Released |
| REVEALED | | The bug is revealed. | Hidden | Pinned |
| EXPIRED | | This hunt ended after inactivity. | Hidden | Pinned |

Resolved hunts show one primary button: "See the debrief".

### 5.4 Diagnosis sheet

- Opens from "Name the bug". One text area (10 to 500 characters), a counter, attempts left, a hint line: "Describe what the student believes, not what it did wrong."
- On send: 202, sheet closes, status line shows "Checking your diagnosis…".
- On `diagnosis.evaluated`: a result card in the conversation with the translated feedback code. MATCH: red pinned bug and "That's the bug." PARTIAL and MISS: ink text with attempts left.

### 5.5 The AHA moment

The one animation of the product, 900 ms:

1. The student's reply arrives with `reaction: AHA`; its bubble shows "Oh, I get it now!" under the text.
2. In the header the pinned bug lifts off its pin and fades; the pin line stays.
3. The status line becomes "It understood." and the primary button "See the debrief" appears.

With reduced motion, step 2 is an instant swap to the released form. No confetti, no sound by default.

### 5.6 Hints and giving up

- Hint shows its cost before revealing ("Hint, minus 10 points"); revealed hints stay pinned above the composer as small notes.
- Give up asks once, inline (not a browser dialog): "Reveal the bug and end this hunt?" with "Reveal" and "Keep teaching".

### 5.7 Turn lifecycle on the client

```mermaid
sequenceDiagram
  participant U as Learner
  participant S as Hunt screen
  participant Q as Query cache
  participant API as API
  participant RT as SSE
  U->>S: Send (tap)
  S->>S: Idempotency key created, bubble shown as "sending"
  S->>API: createTurn (key, huntVersion, message)
  API-->>S: 202 turn PENDING
  S->>Q: Set hunt.pendingTurnId, show thinking
  RT-->>S: turn.completed (turnId)
  S->>API: getTurn, getHunt
  S->>Q: Replace turn, replace hunt
  S->>U: Student reply and reaction
```

- If no signal comes within 3 seconds, the screen also polls `getTurn` every second, 30 times at most. After that: "The student did not answer. Send again?" (a new key).
- `turn.failed`: the learner's bubble shows "Not delivered, the student was unavailable" with "Send again". The text is kept.
- `HUNT_VERSION_MISMATCH` or `HUNT_NOT_ACTIVE`: reload the hunt, keep the typed text in the composer, show the real state.

## 6. Other learner screens

### 6.1 Starting a hunt

One column, four steps on one page, each a row of large choices: subject, topic, difficulty (Easy, Medium, Hard, each with one line: "shows often", "shows sometimes", "shows only when you ask the right question"), language (Arabic, French, English, and "mix languages like a real classmate"). Difficulties and languages without a published misconception are hidden, from `availableDifficulties` and `availableLanguages`. One button: "Meet the student".

### 6.2 Debrief

From top to bottom: outcome sentence; the misconception card (title, the wrong belief, why it is tempting, the correct idea) with the pinned bug; the conversation replayed with symptom turns marked by a small red bug in the margin and the correction turn marked "fixed here"; the diagnoses with their feedback; the score as one line of parts (find, fix, hints, efficiency, total); "Practise next" topics.

### 6.3 Gap report

- Three counts at the top: Mastered, Spotted not fixed, Blind spots.
- A list grouped by result, blind spots first. Each row: misconception title, topic, times played, last played. Blind spots carry the red bug; the others an ink mark.
- Filter by subject (in the URL). "Practise this topic" starts a hunt on it.
- Empty state: "Play your first hunt to see your gaps."

### 6.4 Classes (learner)

Join by code: six large character boxes, then a clear consent choice in two sentences:
"Share my totals with the instructor" or "Keep my totals private". The instructor never sees conversations either way. Leaving a class is one confirm step.

## 7. Instructor and administrator screens

### 7.1 Misconception editor

- One column, in the order a teacher thinks: topic and difficulty, title, the wrong belief, why it is tempting, the correct idea, how it shows (up to 5 symptoms), hints (up to 3, by level), course label.
- A live checklist on the side (below on phones) mirrors `MISCONCEPTION_INCOMPLETE`: correct idea, why tempting, one symptom, one hint.
- "Play it" starts a trial hunt in a new tab. "Submit for review" is enabled when the checklist is complete.
- Drafts autosave with `If-Match`; on `VERSION_MISMATCH` the editor shows both versions and lets the author choose.

### 7.2 Class report

Two parts: per misconception (plays, spotted %, fixed %, as two thin horizontal bars in ink), with "Not enough plays yet" under 5; then learners who consented, with their three counts. A sentence above both: "Conversations are never shown."

### 7.3 Administration

Dense tables on 1120 px, filters in the URL, every write with a required reason field and a confirmation line that repeats what will change. The review screen shows the misconception on the left and the decision on the right; on phones they stack.

## 8. Data and network

### 8.1 Interceptor order

1. Add `X-App-Platform: WEB`, `X-App-Version`, `X-Request-Id`, `Accept-Language`.
2. Add the bearer token.
3. On `426 APP_VERSION_UNSUPPORTED`: show the update screen ("A new version is ready", reload).
4. On `401 TOKEN_EXPIRED`: one refresh at a time (a shared promise), then replay once with the same `Idempotency-Key`.
5. Other 401: clear tokens, go to sign-in, keep the intended route.
6. Map every `Problem.code` through `errors.*` translations; never show `title` or `detail`.

### 8.2 Idempotency

- A key is created **on the tap**, stored with the mutation, reused for its retries, discarded when the result is known.
- Retries: only while the screen of the action is open, with the same key, with backoff and jitter (`docs/03-errors.md` section 4).
- Nothing is queued for later. Offline: the composer keeps the text and the send button says "Offline".

### 8.3 Query keys and cache

| Key | Stale time | Notes |
| --- | --- | --- |
| `['config']`, `['subjects']`, `['topics', subjectId]` | 5 minutes | ETag and 304 |
| `['me']` | 0 | Refetched on focus |
| `['hunt', id]` | 0 | Replaced from responses and signals; never edited optimistically except `pendingTurnId` |
| `['turns', huntId]` | 0 | Infinite query; new turns appended |
| `['report', subjectId?]` | 0 | Invalidated by `report.updated` |
| `['debrief', huntId]` | Infinity once loaded | Not stored outside memory |

### 8.4 Realtime

- One SSE connection per tab while visible; closed when hidden.
- On open: `Last-Event-ID` from memory; on reconnect: 1, 2, 5, 10, then 30 s with 20 % jitter; after three failures, `syncEvents` polling (every 5 s while a turn or diagnosis is pending, else 30 s).
- On becoming visible: `syncEvents?since=` until `hasMore: false`.
- Signals on the same hunt within one second are grouped into one reload.

| Event | Invalidates |
| --- | --- |
| `turn.completed`, `turn.failed` | `['turns', parentId]`, `['hunt', parentId]` |
| `diagnosis.evaluated` | `['hunt', parentId]`, the diagnosis card |
| `hunt.resolved`, `hunt.expired` | `['hunt', id]`, `['hunts']` |
| `report.updated` | `['report']`, `['me']` |
| `misconception.review_decided` | `['misconception', id]`, `['misconceptions']` |
| `class.member_joined` | `['class', id]` |
| `admin.review_submitted`, `admin.turn_flagged` | `['reviews']`, `['flags']` |
| Unknown type | Nothing; `syncEvents` continues |

### 8.5 Tokens

Access token in memory; refresh token in `sessionStorage` (accepted risk, `docs/07-security.md`). Sign-out clears both and closes the stream.

## 9. Languages and direction

### 9.1 Rules

- `<html lang dir>` follows the interface language; Arabic sets `dir="rtl"`.
- Logical properties only; icons that show direction (back, send) are mirrored, others are not.
- No visible text in code: every string is a key in `ar.json`, `fr.json`, `en.json`; a missing key fails CI.
- ICU plurals: Arabic has six forms (zero, one, two, few, many, other); every count string defines them.
- Dates: stored in UTC, shown in the user's time zone with `Intl.DateTimeFormat` and Latin digits.
- The hunt language can differ from the interface language: the chat follows the hunt, the interface stays.

### 9.2 Key strings

Native speakers review all three columns before the demo.

| Key | English | French | Arabic |
| --- | --- | --- | --- |
| `hunt.action.diagnose` | Name the bug | Nommer l'erreur | سمِّ الخطأ |
| `hunt.action.hint` | Hint | Indice | تلميح |
| `hunt.action.giveUp` | Give up | Abandonner | استسلم |
| `hunt.status.active` | Teach, ask, and watch what it gets wrong. | Expliquez, questionnez, et repérez ce qui cloche. | اشرح واسأل، ولاحظ أين يخطئ. |
| `hunt.status.thinking` | The student is thinking… | L'élève réfléchit… | الطالب يفكّر… |
| `hunt.status.correcting` | You found it. Now fix it. | Trouvé. Maintenant, corrigez-le. | وجدته. الآن صحّحه. |
| `hunt.status.solved` | It understood. | Il a compris. | لقد فهم. |
| `reaction.CONFIDENT` | Confident | Sûr de lui | واثق |
| `reaction.INSISTS` | Insists | Insiste | يُصرّ |
| `reaction.CONFUSED` | Confused | Perdu | مرتبك |
| `reaction.AHA` | Oh, I get it now! | Ah, j'ai compris ! | آه، فهمت الآن! |
| `feedback.CORRECT` | That's the bug. | C'est bien l'erreur. | هذا هو الخطأ بالضبط. |
| `feedback.RIGHT_AREA_WRONG_BELIEF` | Right area, different belief. | Bonne piste, mais ce n'est pas cette croyance. | الاتجاه صحيح، لكن المعتقد مختلف. |
| `feedback.DESCRIBES_SYMPTOM_NOT_BELIEF` | That's the symptom. What belief causes it? | C'est le symptôme. Quelle croyance le cause ? | هذا هو العَرَض. ما المعتقد الذي يسبّبه؟ |
| `feedback.TOO_VAGUE` | Too vague. Name the exact belief. | Trop vague. Nommez la croyance précise. | غامض جدًا. حدّد المعتقد بدقة. |
| `feedback.UNRELATED` | Not this one. Keep teaching. | Pas celle-ci. Continuez à enseigner. | ليس هذا. واصل الشرح. |
| `report.MASTERED` | Mastered | Maîtrisée | متقَن |
| `report.DETECTED_NOT_CORRECTED` | Spotted, not fixed | Repérée, pas corrigée | اكتُشف ولم يُصحَّح |
| `report.BLIND_SPOT` | Blind spot | Angle mort | نقطة عمياء |

## 10. Errors on screen

| Situation | Where | What |
| --- | --- | --- |
| Field error (400, 422) | Under the field | Translated code, the field keeps its value |
| Conflict (409, 412) | Inline banner on the screen | "This changed. Here is the current state." and the reloaded data |
| Quota (429 daily) | Inline panel | "Daily limit reached. Back at 00:00 UTC." with the local time |
| Rate limit (429) | Button | Disabled with a countdown |
| AI unavailable (503) | Status line | "The student is unavailable right now. Try again in a minute." |
| Unexpected (500) | Panel | Generic message and the `traceId` in small type, with a Copy button |
| Offline | Thin bar at the top | "Offline. Your text is kept." |

No toasts: messages stay where the problem is.

## 11. Accessibility

- WCAG 2.2 AA. Everything works with a keyboard; visible focus ring (2 px ink, offset 2 px).
- The conversation is a log: `role="log"`, `aria-live="polite"`; the student's reply is announced when it arrives, the thinking state once.
- The bug mark has a text label ("hidden bug", "bug found", "bug fixed").
- The diagnosis sheet traps focus and returns it to the button; Esc closes it.
- Text resizes to 200 % without loss; no text in images.
- Reduced motion removes the AHA lift and all fades.

## 12. Performance

| Budget | Target |
| --- | --- |
| Initial JavaScript, learner app | Under 170 KB compressed |
| Largest contentful paint | Under 2 s on a mid-range phone on 4G |
| Interaction to next paint | Under 200 ms |
| Fonts | Subset, `font-display: swap`; Arabic only when needed |
| Hunt screen | Opens from cache instantly, then revalidates |

Routes are code-split; the admin build is separate; Lighthouse and the bundle budget run in CI.

## 13. Security in the browser

- Strict CSP from the server: `default-src 'self'`, no inline script, no third-party script, `frame-ancestors 'none'`, Trusted Types.
- No `dangerouslySetInnerHTML` anywhere (lint rule). Student replies, hints and misconception text are rendered as text.
- No analytics or tracking scripts. Sentry with message text, e-mail and tokens scrubbed before sending.
- The hunt screen never asks the API for anything about the misconception before resolution; the debrief route redirects to the hunt while it is unresolved.

## 14. Tests

| Level | Tool | Covers |
| --- | --- | --- |
| Components | Vitest, Testing Library | Each `ui/` component in three languages and both directions |
| Mocked API | MSW handlers generated from the contract's examples | Feature screens and every error code of their operations |
| End to end | Playwright against Prism, then staging | The scenarios of `method/tests.md` section 4, in ar, fr and en |
| Visual | Playwright screenshots | Hunt screen in every state of section 5.3, light and dark, LTR and RTL |
| Accessibility | axe in Playwright | Every route |
| Network | Playwright with throttling and offline | Send during a cut, resume, no double turn |

## 15. Pitfalls to avoid

1. Using red for anything but the bug.
2. Deciding which buttons to show without `allowedActions`.
3. Showing `title` or `detail` of an error, or any hard-coded text.
4. Rendering model output as HTML or Markdown with links.
5. Generating the idempotency key at send time instead of at the tap, or queueing an action for later.
6. Optimistic updates on verdicts, scores or hunt status.
7. Left and right instead of start and end.
8. Toasts and browser dialogs.
9. Caching API responses in the service worker.
10. Editing the generated client.

## 16. Checklist

- [ ] Tokens and fonts in place; red used only for the bug.
- [ ] Every route has empty, loading, error and offline states; the hunt screen has thinking.
- [ ] Buttons come from `allowedActions`.
- [ ] Idempotency keys created on tap; retries with the same key; no deferred actions.
- [ ] SSE with resume, polling fallback, grouped reloads.
- [ ] All strings in three languages, ICU plurals, RTL screenshots reviewed.
- [ ] Keyboard and screen reader pass on the hunt screen.
- [ ] Bundle and LCP budgets met.
- [ ] Playwright scenarios green in three languages.
