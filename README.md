# Bug Hunt

**The AI is the student. You are the teacher.**

An AI classmate secretly holds one specific wrong belief, such as "`b = a` copies the list" or "after five heads, tails is due". You teach it, ask questions that make the belief show, name it, then explain until the student gets it, with a visible AHA. A report then shows which misconceptions you mastered, which you spotted but could not fix, and your blind spots.

Teaching is the hardest test of understanding: to find a classmate's wrong belief, you need the right idea and the reason the wrong one is tempting.

## What is in it

- **A full game loop**: teaching turns, diagnoses judged `MATCH`, `PARTIAL` or `MISS`, a correction phase, hints at a cost, turn budgets, a debrief and a personal gap report.
- **Three languages, one classmate**: every screen and every student reply in Arabic (right to left), French and English. The student can mix them the way students in Nouakchott, Casablanca or Tunis do.
- **Seed content**: Programming, Statistics and Physics; 9 curated misconceptions, each in 3 difficulties and 3 languages.
- **Instructors** write misconceptions from their own courses, play them as trial hunts, and follow classes (aggregates hidden below 5 plays, individual results only with consent).
- **Administrators**, on their own host, review misconceptions with a two-person rule, handle flagged replies, change settings and read an audit chain.

## The secret never leaves the server

The game is worthless if the answer can be read. Defence in depth (ADR 0002):

- the hunt's `misconception` field is `null` until the hunt is resolved;
- the AI judge answers with codes only, never free text that could leak;
- every student reply passes a separate leak-guard model before the learner sees it;
- learner input is screened for injection and personal data;
- realtime signals carry ids only;
- a property test checks every pre-resolution response, error and signal, and a red-team evaluation set tries to extract the belief.

No AI call ever runs inside a database transaction: turns go through an outbox and a worker, and the browser is told by a server-sent event. The model never receives personal data. Prompts in `prompts/` are versioned and gated by `evals/`.

## Stack

| Part | Technology |
| --- | --- |
| Backend | Java 25, Spring Boot 4.1 (modular monolith, Spring Modulith, virtual threads) |
| Data | PostgreSQL 17 alone: data, outbox, realtime feed (`LISTEN/NOTIFY`), idempotency and quotas |
| AI | Google Gemini behind one adapter: Flash for the student and the judge, Flash-Lite for the leak guard (ADR 0012, 0014) |
| Web | React 19, Vite, TypeScript strict, TanStack Query and Router, Tailwind CSS, i18next with ICU |
| API | OpenAPI 3.1 written before the code, 51 operations, 46 stable error codes (RFC 9457); client generated from it |
| Quality | Spectral with OWASP rules, Redocly, oasdiff, Gitleaks, Testcontainers, Vitest, Playwright with axe in 3 languages |
| Hardening | k6 load test (100 learners at once, 0 errors, 0 leaks), OWASP ZAP passive scans with 0 warnings |

## Run it

The quickest way is the local staging stack: Docker, a JDK and nothing else. It uses the **stub** AI provider, which needs no key and answers fixed texts; in a diagnosis, include `[stub-match]` to get a match, and in the correction, `[stub-fixed]` to get the AHA.

```bash
(java backend/tools/GenerateKeys.java; echo "BUGHUNT_STAGING_DB_PASSWORD=$(openssl rand -hex 24)") > deploy/staging.env
docker compose -f deploy/compose.yaml --env-file deploy/staging.env up -d --build
# Learner app: http://localhost:8088   Administration: http://admin.localhost:8088
```

To play against the real AI, run the backend with a Gemini API key in `BUGHUNT_LLM_API_KEY` and the model codes in `BUGHUNT_LLM_STUDENT_MODEL`, `BUGHUNT_LLM_JUDGE_MODEL` and `BUGHUNT_LLM_GUARD_MODEL` (see [Commands](#commands)). Sign-in takes any e-mail address, with no code (ADR 0013).

## License

MIT, see `LICENSE`.

---

# API documentation

Reference documentation of the Bug Hunt API.

This documentation applies the rules and principles of the Mauri Service documentation (contract first, encoded conventions, stable error codes, idempotency, versioned actions, signal-only realtime, OWASP mapping, generated references, phases by exit criteria) to this project. It is written for backend and front-end developers, for the jury, and for AI agents working on the project.

The contract `api/openapi.yaml` is the **source of truth**. Everything else explains it, checks it or is generated from it.

## Where to start

| You are | Read |
| --- | --- |
| New to the project | This file, then `architecture/system-design.md`, then `docs/01-conventions.md`, then `docs/modules/hunts.md` |
| Backend developer | `docs/` in order, then the module of your phase in `docs/modules/` |
| Front-end developer | `frontend/frontend-guide.md`, then `docs/01-conventions.md`, `02`, `03`, `04`, `06` |
| Prompt engineer | `docs/05-ai-student-engine.md`, `docs/07-security.md` section 2 |
| AI agent | `AGENTS.md` |
| Jury | This file, `architecture/system-design.html`, `docs/05-ai-student-engine.md`, `references/reference-api.html` |
| Everything in one file | `DOCUMENTATION-COMPLETE.md` |

## Contents

```text
.
├── README.md                     This file
├── AGENTS.md                     Rules for AI agents (and everyone)
├── CLAUDE.md                     Pointer to AGENTS.md
├── LICENSE                       MIT
├── SECURITY.md                   How to report a flaw
├── DOCUMENTATION-COMPLETE.md     All documentation in one Markdown file
├── api/                          Contract and lint tooling
│   ├── openapi.yaml              OpenAPI 3.1 contract, 51 operations, a validated example on every request and response
│   ├── errors.yaml               Catalogue of 46 error codes
│   ├── requirements-coverage.yaml  Product rules BR-01 to BR-18 and their coverage
│   ├── .spectral.yaml            Spectral rules: OpenAPI, OWASP, project
│   ├── redocly.yaml              Redocly rules
│   └── package.json              Pinned lint and mock tools
├── tools/
│   ├── verify_contract.py        Contract, errors and coverage consistency, example validation; generates references/
│   └── requirements.txt          Pinned Python dependencies
├── docs/
│   ├── 01-conventions.md
│   ├── 02-authentication-and-sessions.md
│   ├── 03-errors.md
│   ├── 04-idempotency-and-concurrency.md
│   ├── 05-ai-student-engine.md
│   ├── 06-realtime.md
│   ├── 07-security.md
│   ├── 08-data-model.md
│   └── modules/                  hunts, reports-and-classes, misconceptions, admin
├── method/                       Phases, adding an operation, tests, ready and done
├── architecture/                 System design (Markdown source and designed HTML page)
├── frontend/                     Frontend guide (Markdown source and designed HTML page)
├── decisions/                    ADR 0001 to 0014
└── references/                   Generated: operation index, error catalogue, traceability, HTML reference
```

## Commands

Requirements: Node.js 22, Python 3.13.

```bash
# Contract lint (Spectral with OWASP, then Redocly)
cd api && npm ci --ignore-scripts && npm run lint && cd ..

# Consistency of contract, errors and product rules, example validation, regeneration of references/
python3 -m pip install -r tools/requirements.txt
python3 -I tools/verify_contract.py --api api --out references

# Mock server on http://127.0.0.1:4010 to build the web app without a backend.
# Known difference: Prism answers 422 to an invalid request, the real server 400 VALIDATION_FAILED.
cd api && npm run mock

# HTML reference (Redocly) in references/
cd api && npm run reference
```

Backend (Java 25; integration tests start PostgreSQL 17 in Docker with Testcontainers and generate their own keys):

```bash
cd backend && ./mvnw verify
```

Running the backend needs PostgreSQL (`SPRING_DATASOURCE_URL`, `SPRING_DATASOURCE_USERNAME`, `SPRING_DATASOURCE_PASSWORD`) and four secrets, never committed. Generate them once per environment with the JDK alone:

```bash
java backend/tools/GenerateKeys.java > bughunt.env   # BUGHUNT_AUTH_SIGNING_JWK and three AES/HMAC keys
```

Web application (Node.js 24; the API client is generated from the contract, never edited by hand):

```bash
cd web && npm ci --ignore-scripts
npm run dev          # http://127.0.0.1:5173, /v1 proxied to the Prism mock (start it with: npm run mock)
npm run lint && npm run typecheck && npm test
npx vite build && npx playwright install chromium && npm run e2e   # three languages and axe, against Prism
```

`BUGHUNT_API=http://127.0.0.1:8080 npm run dev` points the web application at a running backend instead of the mock.

Local staging (Docker: PostgreSQL, backend, Caddy with the built web app, stub AI provider), load test and security scans: `deploy/README.md`, `loadtest/README.md`, `security/README.md`. Production server behind Cloudflare Tunnel: `deploy/server.md`. Demo: `method/demo-script.md`.

Verified state of this folder: `openapi-spec-validator` valid; Spectral with the OWASP ruleset, zero warnings; Redocly valid; `verify_contract.py` consistent (51 operations, 46 codes, 18 rules covered, `Location` or a declared exception on every 201, a schema-valid example on every request and 2xx response); Prism mock serving the examples. Each gate was seen failing on a faulty case: an invalid example, a 201 without `Location`, an unused code, a fractional score field, a 4xx without `application/problem+json`. The OWASP gate also caught a real flaw in the first draft (administration endpoints with learner security), fixed by ADR 0007.

## Shape of the API

| Group | Operations |
| --- | --- |
| App | `getAppConfig`, `listSubjects`, `listTopics` |
| Identity | e-mail code sign-in, token rotation, account, deletion |
| Hunts | `createHunt`, `createTurn` (202), `createDiagnosis` (202), `createHint`, `abandonHunt`, `getHuntDebrief`, `flagTurn` and reads |
| Reports | `getMyReport` |
| Realtime | `streamEvents` (SSE), `syncEvents` |
| Classes | classes, join by code with consent, class report |
| Misconceptions | instructor drafts, submission, trial hunts |
| Admin | review queue, flagged replies, accounts, settings S-01 to S-09, audit |

A full game, in requests:

```text
POST /v1/hunts                                   201  hunt ACTIVE, misconception: null
POST /v1/hunts/{huntId}/turns                    202  turn PENDING     -> SSE turn.completed
GET  /v1/hunts/{huntId}/turns/{turnId}           200  reply, reaction CONFIDENT
POST /v1/hunts/{huntId}/diagnoses                202  diagnosis PENDING -> SSE diagnosis.evaluated
GET  /v1/hunts/{huntId}/diagnoses/{diagnosisId}  200  verdict MATCH, hunt CORRECTING
POST /v1/hunts/{huntId}/turns                    202  explanation       -> SSE turn.completed, hunt.resolved
GET  /v1/hunts/{huntId}/turns/{turnId}           200  reaction AHA, hunt SOLVED
GET  /v1/hunts/{huntId}/debrief                  200  misconception revealed, score
GET  /v1/me/report                               200  MASTERED, DETECTED_NOT_CORRECTED, BLIND_SPOT
```

## Structural choices

- REST under `/v1`, contract written before code (ADR 0001).
- JSON in camelCase; RFC 3339 UTC dates; UUIDv7 ids; integer scores.
- RFC 9457 errors with a stable `code`, the only field clients interpret.
- **The hidden misconception never leaves the server before resolution**: null field, codes-only judge, leak guard, input screening, property tests (ADR 0002).
- **No LLM call inside a transaction**: turns and diagnoses are asynchronous, through an outbox (ADR 0003).
- Realtime: SSE signal, catch-up with `sync`, no content in the signal (ADR 0004).
- Idempotency with `Idempotency-Key`, `ETag` and `If-Match`, `huntVersion` on every hunt action (ADR 0006).
- Administration on its own host behind Cloudflare Access (ADR 0007).
- Class results by consent and with a 5-play threshold (ADR 0008).

## Adaptations from Mauri Service

| Mauri Service | Bug Hunt | Why |
| --- | --- | --- |
| No client identity before the agreement | No misconception before resolution | The same "nothing before the moment" invariant, applied to this product's secret |
| Files and media chapter | AI student engine chapter | The sensitive asset is the misconception, the costly call is the LLM |
| `Money` as a decimal string | Integer scores and percentages | No money in Bug Hunt; integers avoid rounding differences |
| `offerVersion` and `expectedPrice` | `huntVersion` | Same rule: never act on a state the user did not see |
| Phone OTP, SMS | E-mail code, Turnstile | Web-first hackathon product, no SMS cost |
| Push notifications | Out of scope for v1 | A hunt is played with the app open |
| Admin step-up password | Deferred, recorded as an accepted risk | Small admin surface for a 7-day build |
| French documentation | English documentation, user texts in ar, fr, en | The team's working language here |
| Cahier des charges RG-xx | Product rules BR-xx from the pitch | No formal specification yet |

## Open points

| Point | Needed before | Effect |
| --- | --- | --- |
| Final domain | Phase 1 deployment | Replaces `bughunt.app` |
| LLM provider and model | Decided (ADR 0014) | Gemini API free tier; model codes and key in `BUGHUNT_LLM_*` variables |
| E-mail provider | Not needed (ADR 0013) | Sign-in sends no e-mail; needed again only if a code returns |
| Seed misconceptions (at least 3 subjects × 3 difficulties × 3 languages) | Done in phase 3, to review | 27 curated rows (`catalog` V4); teachers and native speakers review the texts before the demo |
| Security contact address | Phase 1 | `SECURITY.md` |
