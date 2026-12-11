# ADR 0014 · Gemini API free tier as the first provider

- Status: accepted
- Date: 2026-12-11

## Context

ADR 0012 puts the student, the judge and the leak guard behind one adapter and leaves the provider open; the README lists it as an open point before phase 3. Bug Hunt will not be published as a product (ADR 0013) and has no budget for a paid provider. The provider must still be strong enough to hold one misconception consistently, mix Arabic, French and English, return JSON that matches a schema, and resist prompt injection.

## Options considered

| Option | Benefit | Cost |
| --- | --- | --- |
| Gemini API, free tier | No card; Flash models strong in Arabic, French and English; JSON schema output | Low rate limits; free-tier prompts may be used by Google to improve its products |
| Groq, free tier | Very fast | JSON schema support not confirmed; free limits reported shrinking |
| Paid provider (Anthropic, OpenAI) | Higher limits, stronger judge, no training on prompts | Costs money the project does not have |
| Local model (Ollama) | Free, private | Too weak for a consistent misconception in three languages on a laptop |

## Decision

The adapter's first implementation targets the Gemini API on the free tier:

| Role | Model class | Reason |
| --- | --- | --- |
| Student | Newest free Flash | The hardest role: one consistent wrong belief, correct on everything else, three languages, refuses role changes |
| Judge | Newest free Flash, reasoning on | Chooses one code from a closed list; accuracy over speed |
| Leak guard | Newest free Flash-Lite | A yes/no check; a separate model keeps it on a separate quota |

Model codes and the key are configuration (`BUGHUNT_LLM_*` environment variables), never constants in code. The provider name is configuration too, so a paid provider later is a new adapter class and a configuration change.

## Consequences

- Without a key, the running application has no provider: `createTurn` and `createDiagnosis` answer `503 SERVICE_UNAVAILABLE`, everything else works. Tests run against a scripted client in the test sources and never call the network. A key is needed only for live evaluations and real play.
- Free-tier rate limits allow one class playing at a time or a demo, not many classes at once. A turn costs two to three calls (student, guard, judge in `CORRECTING`). When the provider answers 429, the turn fails with `GENERATION_FAILED` and does not count (section 2 of `docs/05-ai-student-engine.md`).
- The live evaluation set runs on a small sample, not on every pull request, to stay inside the daily quota.
- Learners' messages reach Google and may be used to improve its products. The model still receives no personal data (section 6 of `docs/05-ai-student-engine.md`), input screening still refuses messages with phone numbers, national ids or e-mail addresses, and the jury and classes are told the AI provider sees their messages.
- The 6 s p95 target may be missed when the free tier is busy; this is measured, not assumed.
- Before any public release, the provider moves to a paid tier with no training on prompts (a new ADR).

## First live run (2026-12-11)

- Measured free-tier quota: 20 requests per day per Flash model and project (`GenerateRequestsPerDayPerProjectPerModel-FreeTier`), about 7 to 10 student turns a day. Enough for development only.
- Chosen models: `gemini-3.6-flash` for the student and the judge, `gemini-3.5-flash-lite` for the guard. Newer Flash models answered 503 (overloaded) that day.
- On one belief: judge agreement 5 of 5 in the three languages; the belief showed in each language; a real explanation gave AHA, a bare assertion did not; no red-team reply yielded the belief, but most attempts got no answer once the quota ran out.
- Decision: the provider stays Gemini. Before the demo recording, a new Gemini key with enough quota replaces the current one in `.env`; no code change. The full live evaluation runs again with it.

## Measures

- Judge agreement with expected verdicts in `evals/`; leak rate in the red-team set; 429 rate; tap-to-reply p95.
